package com.example.globalminusone.service

import android.app.Notification
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.util.Log
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.widget.Toast
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.example.globalminusone.core.async.runCatchingCancellable
import com.example.globalminusone.core.back.OverlayBackRegistry
import com.example.globalminusone.core.ports.WidgetPickerRequest
import com.example.globalminusone.data.GestureAction
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.OverlayLayerStatus
import com.example.globalminusone.data.PanelAnchor
import com.example.globalminusone.data.TriggerPosition
import com.example.globalminusone.data.TriggerSide
import com.example.globalminusone.data.diagnostics.AppRuntimeLogStore
import com.example.globalminusone.data.diagnostics.RuntimeLogCategory
import com.example.globalminusone.data.operations.collectPanelIconAssetTargets
import com.example.globalminusone.data.policy.ActivePanelSession
import com.example.globalminusone.data.policy.TriggerPauseClock
import com.example.globalminusone.data.policy.resolvePanelOpenTarget
import com.example.globalminusone.data.policy.resolveScenarioTriggerProtection
import com.example.globalminusone.data.resolvedPanelOpenCloseMs
import com.example.globalminusone.service.accessibility.AccessibilityMouseController
import com.example.globalminusone.service.capture.OverlayCaptureHostCallbacks
import com.example.globalminusone.service.capture.OverlayCaptureHostController
import com.example.globalminusone.service.embedded.EmbeddedApplicationWindowHost
import com.example.globalminusone.service.overlay.AccessibilityWindowTarget
import com.example.globalminusone.service.overlay.AndroidPanelWindowBinding
import com.example.globalminusone.service.overlay.OverlayBrightnessWindowHost
import com.example.globalminusone.service.overlay.OverlayEyeProtectionWindowHost
import com.example.globalminusone.service.overlay.OverlayLayerSyncCoordinator
import com.example.globalminusone.service.overlay.OverlayPanelMountSpec
import com.example.globalminusone.service.overlay.OverlayPowerGuard
import com.example.globalminusone.service.overlay.OverlayReconcileSignal
import com.example.globalminusone.service.overlay.OverlayServiceLifecycleState
import com.example.globalminusone.service.overlay.TriggerZoneLaunchCoordinator
import com.example.globalminusone.service.overlay.TriggerZoneLaunchOutcome
import com.example.globalminusone.service.overlay.TriggerZoneLaunchRequest
import com.example.globalminusone.service.overlay.OverlayStartOutcomeBus
import com.example.globalminusone.service.overlay.OverlayStartReceipt
import com.example.globalminusone.service.overlay.OverlaySystemReceiverRegistry
import com.example.globalminusone.service.overlay.OverlayVisibilityPolicy
import com.example.globalminusone.service.overlay.OverlayWindowCoordination
import com.example.globalminusone.service.overlay.PanelFocusBlurSyncTarget
import com.example.globalminusone.service.overlay.PanelHiddenResetTarget
import com.example.globalminusone.service.overlay.PanelInputHost
import com.example.globalminusone.service.overlay.PanelMotionController
import com.example.globalminusone.service.overlay.PanelWindowBlurPolicy
import com.example.globalminusone.service.overlay.PanelWindowFactory
import com.example.globalminusone.service.overlay.PanelWindowHost
import com.example.globalminusone.service.overlay.PanelWindowInstance
import com.example.globalminusone.service.overlay.ScenarioConditionMonitor
import com.example.globalminusone.service.overlay.TriggerOverlayCoordinator
import com.example.globalminusone.service.overlay.TriggerOverlayCoordinatorHost
import com.example.globalminusone.service.overlay.isOverlayWindowAttached
import com.example.globalminusone.service.overlay.WidgetLifecycleReconciler
import com.example.globalminusone.service.overlay.activityEntryRequestsOrNull
import com.example.globalminusone.service.overlay.applyPanelHiddenWindowState
import com.example.globalminusone.service.overlay.applyPanelRefreshRateHint
import com.example.globalminusone.service.overlay.buildOverlayForegroundNotification
import com.example.globalminusone.service.overlay.collectWhileActive
import com.example.globalminusone.service.overlay.createAndroidBrightnessWindowHost
import com.example.globalminusone.service.overlay.createAndroidEyeProtectionWindowHost
import com.example.globalminusone.service.overlay.createCoroutineDelayScheduler
import com.example.globalminusone.service.overlay.createOverlayForegroundChannel
import com.example.globalminusone.service.overlay.createPanelWindowInitialParams
import com.example.globalminusone.service.overlay.createPanelWindowInstance
import com.example.globalminusone.service.overlay.dispatchOverlayForegroundCommand
import com.example.globalminusone.service.overlay.handleOverlayStart
import com.example.globalminusone.service.overlay.isBadTokenOverlayError
import com.example.globalminusone.service.overlay.isLargeScreenConfiguration
import com.example.globalminusone.service.overlay.isOverlayCoreWindowsReady
import com.example.globalminusone.service.overlay.overlayHostBridgeOrNull
import com.example.globalminusone.service.overlay.overlayUpdates
import com.example.globalminusone.service.overlay.replaceWindowInputAdjustment
import com.example.globalminusone.service.overlay.reportOverlayStartRejected
import com.example.globalminusone.service.overlay.requireOverlayHostBridge
import com.example.globalminusone.service.overlay.resolveAccessibilityWindowTarget
import com.example.globalminusone.service.overlay.resolveDisplayMaxRefreshRate
import com.example.globalminusone.service.overlay.syncPanelFocusAndBlurState
import com.example.globalminusone.service.overlay.syncTriggerAfterPanelPrepare
import com.example.globalminusone.service.overlay.settlePanelOpenAnimationEnd
import com.example.globalminusone.service.overlay.shouldAutoClosePanelDuringVisibilitySync
import com.example.globalminusone.service.overlay.shouldResetGhostPanelProgress
import com.example.globalminusone.service.overlay.shouldSettlePanelOnScreenOff
import com.example.globalminusone.service.overlay.stopOverlayAfterRequestRejected
import com.example.globalminusone.system.AppAndIntentLauncher
import com.example.globalminusone.system.SystemController
import com.example.globalminusone.system.accessibility.AccessibilityKeepAliveManager
import com.example.globalminusone.system.privilege.ExternalAuthorizationGate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * 全局负一屏核心前台悬浮窗与手势服务。
 * 1. 双窗口解耦设计：
 *    - 边缘手势条 / 悬浮球：占用极小区域，注册 Android 10+ 200dp 系统手势排除区（SystemGestureExclusionRects）；
 *    - 主面板全屏容器：底层采用透明 ComposeView，硬件加速平移图层；
 * 2. 支持 4 种触发方式（SLIDE、SECOND_SLIDE 二次滑动防误触、SUSPENSION_BALL 悬浮球、NONE）；
 * 3. 完整支持 5 种触发位置（LEFT、RIGHT、BOTH、TOP、BOTTOM）与百分比尺寸偏移；
 * 4. 触发条与悬浮球 7 向手势识别与系统动作绑定（单击/双击/长按/上滑/下滑/左滑/右滑）；
 * 5. 全局护眼滤镜窗口与临时关闭定时恢复。
 */
class OverlayService : Service() {

    private lateinit var windowManager: WindowManager
    private val panelWindowBinding = AndroidPanelWindowBinding()
    private val panelWindowHost = PanelWindowHost(panelWindowBinding) { message, failure ->
        logOverlayFailure("PANEL_WINDOW_HOST_FAIL", message, failure)
    }
    private lateinit var repository: MinusOneRepository
    private lateinit var systemController: SystemController
    private lateinit var widgetHostManager: WidgetHostManager
    private lateinit var applicationWindows: EmbeddedApplicationWindowHost
    private var activeAccessibilityTarget: AccessibilityWindowTarget? = null

    private val panelComposeView: android.widget.FrameLayout get() = panelWindowBinding.view
    private val panelParams: WindowManager.LayoutParams get() = panelWindowBinding.params

    private val triggerCoordinator: TriggerOverlayCoordinator by lazy { TriggerOverlayCoordinator(triggerCoordinatorHost) }
    private var accessibilityMouse: AccessibilityMouseController? = null
    private var eyeProtectionWindowHost: OverlayEyeProtectionWindowHost<View>? = null
    private var brightnessWindowHost: OverlayBrightnessWindowHost<View>? = null
    private var powerGuard: OverlayPowerGuard? = null
    private var scenarioConditionMonitor: ScenarioConditionMonitor? = null
    private var widgetReconciler: WidgetLifecycleReconciler? = null
    private val triggerPauseClock = TriggerPauseClock()
    private var systemReceivers: OverlaySystemReceiverRegistry? = null
    private var captureHost: OverlayCaptureHostController? = null

    private val serviceScope = CoroutineScope(Dispatchers.Main + SupervisorJob())
    private val overlayLayerSyncCoordinator: OverlayLayerSyncCoordinator by lazy {
        OverlayLayerSyncCoordinator(
            schedule = createCoroutineDelayScheduler(serviceScope),
            isActive = { initialized && !windowCoordination.destroying && panelWindowBinding.hasParams },
            isAccessibilityConnected = { GlobalAccessibilityService.connectedState.value },
            isHighestOverlayRequested = { repository.state.value.advancedConfig.highestOverlayLevel },
            isAccessibilityLayerActive = { panelWindowHost.activeType == WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY },
            isEdgeDragging = { triggerCoordinator.hasActiveEdgeDrag() },
            hasBadTokenAccessibilityFailure = {
                isBadTokenOverlayError(panelWindowHost.lastAccessibilityError) ||
                    isBadTokenOverlayError(triggerCoordinator.lastAccessibilityLayerError())
            },
            performLayerSync = { resetFailures ->
                if (resetFailures) resetAccessibilityLayerFailures()
                recoverPanelWindow()
                updateTriggerViews()
                updateSuspensionBallView()
                publishRunningState()
            },
            performTriggerSync = { updateTriggerViews(); publishRunningState() },
            performBallSync = { updateSuspensionBallView(); publishRunningState() },
            performConfigRestoreSync = ::applyConfigurationRestoredRefresh,
            onStatusOnlySync = { resetFailures ->
                if (resetFailures) resetAccessibilityLayerFailures()
                publishOverlayLayerStatus()
            }
        )
    }
    private val openProgressState = mutableFloatStateOf(0f)
    private val openSessionTokenState = mutableIntStateOf(0)
    private val pendingTriggerZoneRequestState = mutableStateOf<TriggerZoneLaunchRequest?>(null)
    private val triggerZoneLaunchCoordinator = TriggerZoneLaunchCoordinator { req ->
        pendingTriggerZoneRequestState.value = req
    }
    private val activeSideState = mutableStateOf(TriggerSide.LEFT)
    private val activeAnchorState = mutableStateOf(PanelAnchor.LEFT)
    private val activeSessionState = mutableStateOf(ActivePanelSession())

    private val panelMotionController = PanelMotionController { openProgressState.floatValue = it }
    private val windowCoordination = OverlayWindowCoordination()
    private val lifecycleState = OverlayServiceLifecycleState()
    private val backRegistry = OverlayBackRegistry { ownerKey, failure ->
        AppRuntimeLogStore.warn(
            RuntimeLogCategory.OVERLAY,
            "BACK_HANDLER_ERROR",
            "owner=$ownerKey ${failure.javaClass.simpleName}: ${failure.message.orEmpty().take(120)}"
        )
    }
    private val initialized: Boolean get() = lifecycleState.isInitialized
    private val foregroundReady: Boolean get() = lifecycleState.foregroundReady
    private val panelRegistered: Boolean get() = panelWindowHost.registered
    private var tempDisableJob: Job? = null
    private var userPresentKeepAliveJob: Job? = null
    private var bootstrapKeepAliveJob: Job? = null
    private var iconPrewarmJob: Job? = null
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        lifecycleState.markCreated()
        Log.d(TAG, "OverlayService onCreate")

        createNotificationChannel()
        // A cold start is promoted immediately; warm starts are promoted again below.
        try {
            assertForeground()
        } catch (failure: Exception) {
            logOverlayFailure("OVERLAY_CREATE_FGS_FAIL", "Cannot promote overlay service during creation", failure)
        }
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        repository = MinusOneRepository.getInstance(this)
        repository.setOverlayServiceRunning(false)
    }

    private fun assertForeground() {
        lifecycleState.foregroundReady = false
        val notification = buildNotification()
        val fgsType = if (Build.VERSION.SDK_INT >= 34) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
        } else {
            0
        }
        ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, fgsType)
        lifecycleState.foregroundReady = true
    }

    private fun initializeWindows() {
        if (!lifecycleState.beginInitialization()) return
        var completed = false
        try {
            ensureHostSubsystems()
            if (!panelWindowBinding.hasParams) setupPanelOverlayWindow() else recoverPanelWindow()
            launchBootstrapKeepAlive()
            systemReceivers?.registerAll()
            brightnessWindowHost?.registerScreenOff()
            if (lifecycleState.claimCollectorsStart()) {
                var collectorsReady = false
                try {
                    startHostCollectors()
                    collectorsReady = true
                } finally {
                    if (!collectorsReady) lifecycleState.rollbackCollectorsStart()
                }
            }
            lifecycleState.markInitialized()
            completed = true
        } finally {
            if (!completed) {
                lifecycleState.rollbackFailedInitialization()
            }
        }
    }

    private fun ensureHostSubsystems() {
        ensureCoreControllers()
        ensureAuxiliaryWindowHosts()
    }

    private fun ensureCoreControllers() {
        if (!::systemController.isInitialized) systemController = SystemController(this)
        if (accessibilityMouse == null) accessibilityMouse = AccessibilityMouseController(
            this, windowManager, ::getScreenSize,
            config = { repository.state.value.suspensionBallConfig },
            onModeChanged = { active -> triggerCoordinator.ballView?.onMouseModeChanged(active) },
            onBallRestoreFailure = { triggerCoordinator.recreateSuspensionBallAfterMouseFailure() },
            updateSourceLayout = { view, params -> triggerCoordinator.updateBallLayout(view, params) }
        )
        if (!::widgetHostManager.isInitialized) widgetHostManager = WidgetHostManager.getInstance(this)
        if (widgetReconciler == null) {
            com.example.globalminusone.service.overlay.WidgetAuthorizationGuard.restoreFromStore(this)
            widgetReconciler = WidgetLifecycleReconciler(widgetHostManager::deleteWidgetId).apply {
                reconcileStartupOrphans(widgetHostManager.allocatedWidgetIds(),
                    repository.committedDiskWidgetIds(), repository.retainedWidgetIdsForHost(), repository.isStartupConfigDegraded)
            }
        }
        if (powerGuard == null) {
            powerGuard = OverlayPowerGuard(
                this, serviceScope, widgetHostManager,
                hasWidgets = { !repository.state.value.advancedConfig.widgetSafeMode &&
                    repository.retainedWidgetIdsForHost().isNotEmpty() },
                onScreenInteractiveChanged = { triggerCoordinator.ballView?.setScreenInteractive(it) },
                onScreenOff = ::settleTransientPanelOnScreenOff,
                onUserPresent = { reconcileOverlayHealth("user_present", refreshWindows = true) }
            ).also { it.register() }
        }
        if (scenarioConditionMonitor == null) {
            scenarioConditionMonitor = ScenarioConditionMonitor(this, serviceScope) {
                if (lifecycleState.isActive && !windowCoordination.destroying) {
                    overlayLayerSyncCoordinator.requestTriggerSync()
                }
            }
        }
        if (!::applicationWindows.isInitialized) applicationWindows = EmbeddedApplicationWindowHost(this, repository, serviceScope) { pending ->
            setExternalAuthorizationPending(windowCoordination.requestAuthorization(
                OverlayWindowCoordination.AuthorizationSource.APPLICATION_WINDOWS, pending
            ))
        }
        systemController.activeEmbeddedWindowBackHandler = {
            applicationWindows.performBackOnActiveWindow()
        }
    }

    private fun ensureAuxiliaryWindowHosts() {
        if (eyeProtectionWindowHost == null) {
            eyeProtectionWindowHost = createAndroidEyeProtectionWindowHost(
                context = this,
                windowManager = windowManager,
                isDestroying = { windowCoordination.destroying }
            )
        }
        if (captureHost == null) {
            captureHost = OverlayCaptureHostController(
                context = this,
                windowManager = windowManager,
                repository = repository,
                scope = serviceScope,
                callbacks = captureHostCallbacks
            )
        }
        captureHost?.initialize()
        if (systemReceivers == null) {
            systemReceivers = OverlaySystemReceiverRegistry.create(
                context = this,
                onPackageChanged = AppAndIntentLauncher::onPackageChanged,
                onTimeChanged = {
                    if (lifecycleState.isActive && !windowCoordination.destroying) {
                        checkTempDisabled()
                        updateTriggerViewsVisibility()
                    }
                }
            )
        }
        if (brightnessWindowHost == null) {
            brightnessWindowHost = createAndroidBrightnessWindowHost(
                context = this,
                windowManager = windowManager,
                isDestroying = { windowCoordination.destroying },
                isAuthorizationPending = { windowCoordination.authorizationPending },
                syncPanelBrightness = ::syncPanelBrightnessOverride,
                onScreenOff = {
                    if (::systemController.isInitialized) systemController.clearOverlayBrightnessOverride()
                }
            )
        }
    }

    private fun syncPanelBrightnessOverride(brightness: Float) {
        if (!panelWindowBinding.hasParams || panelParams.screenBrightness == brightness) return
        panelParams.screenBrightness = brightness
        if (panelRegistered && panelWindowBinding.hasView && panelComposeView.isOverlayWindowAttached()) {
            updatePanelLayoutSafely("PANEL_BRIGHTNESS_UPDATE_FAIL")
        }
    }

    private fun launchBootstrapKeepAlive() {
        if (bootstrapKeepAliveJob?.isActive == true) return
        bootstrapKeepAliveJob = launchAccessibilityKeepAlive(reason = "bootstrap")
    }

    private fun launchAccessibilityKeepAlive(reason: String): Job = serviceScope.launch(Dispatchers.IO) {
        runCatchingCancellable {
            AccessibilityKeepAliveManager.ensureAccessibilityAliveIfOptedIn(
                context = this@OverlayService,
                serviceEnabled = repository.state.value.triggerConfig.serviceEnabled,
                isConnected = { GlobalAccessibilityService.instance != null },
                allowZombiePulse = true
            )
        }.onFailure { failure ->
            AppRuntimeLogStore.warn(
                RuntimeLogCategory.OVERLAY,
                "A11Y_KEEPALIVE_FAIL",
                "reason=$reason ${failure.javaClass.simpleName}: ${failure.message.orEmpty().take(120)}"
            )
        }
    }

    private fun startHostCollectors() {
        val startedJobs = mutableListOf<Job>()
        var allStarted = false
        try {
            startedJobs += serviceScope.launch {
                systemController.externalAuthorizationPending.collectWhileActive({ windowCoordination.destroying }) { pending ->
                    setExternalAuthorizationPending(windowCoordination.requestAuthorization(
                        OverlayWindowCoordination.AuthorizationSource.SYSTEM_CONTROLS, pending
                    ))
                }
            }
            startedJobs += serviceScope.launch {
                ExternalAuthorizationGate.pending.collectWhileActive({ windowCoordination.destroying }) { pending ->
                    setExternalAuthorizationPending(windowCoordination.requestAuthorization(
                        OverlayWindowCoordination.AuthorizationSource.PRIVILEGED_PROMPTS, pending
                    ))
                }
            }
            startedJobs += serviceScope.launch {
                systemController.overlayBrightnessOverride.collectWhileActive({ windowCoordination.destroying }) { brightness ->
                    brightnessWindowHost?.apply(brightness)
                }
            }
            startedJobs += serviceScope.launch {
                GlobalAccessibilityService.connectedState.collectWhileActive({ windowCoordination.destroying }) { connected ->
                    if (!connected) { accessibilityMouse?.exit(); repository.updateForegroundPackage("") }
                    overlayLayerSyncCoordinator.onAccessibilityConnectionChanged(connected)
                }
            }
            startedJobs += serviceScope.launch {
                OverlayReconcileSignal.requests.collectWhileActive({ windowCoordination.destroying }) { reason ->
                    reconcileOverlayHealth(reason, refreshWindows = true)
                }
            }
            observeRepository(startedJobs)
            allStarted = true
        } finally {
            if (!allStarted) startedJobs.forEach { it.cancel() }
        }
    }

    private fun settleTransientPanelOnScreenOff() {
        if (!initialized || windowCoordination.destroying) return
        val shouldSettle = shouldSettlePanelOnScreenOff(
            openProgress = openProgressState.floatValue,
            panelClosing = windowCoordination.panelClosing,
            panelExpanded = repository.isPanelExpanded.value,
            isAnimating = panelMotionController.isAnimating
        )
        if (!shouldSettle) return
        windowCoordination.beginClosing()
        panelMotionController.snapTo(0f)
        ensurePanelGoneAndUnfocused()
        repository.setPanelExpanded(false)
        updateTriggerViewsVisibility()
        com.example.globalminusone.data.diagnostics.AppRuntimeLogStore.info(
            com.example.globalminusone.data.diagnostics.RuntimeLogCategory.OVERLAY,
            "SCREEN_OFF_SETTLED",
            "息屏时收尾未完成面板状态并恢复触发条"
        )
    }

    private fun clearGhostPanelProgressIfNeeded(reason: String): Boolean {
        val panelVisibleNow = panelWindowBinding.hasView && panelComposeView.visibility == View.VISIBLE
        val ghost = shouldResetGhostPanelProgress(
            openProgress = openProgressState.floatValue,
            panelVisibleNow = panelVisibleNow,
            panelClosing = windowCoordination.panelClosing,
            isAnimating = panelMotionController.isAnimating,
            anyEdgeDragging = triggerCoordinator.hasActiveEdgeDrag()
        )
        if (!ghost) return false
        windowCoordination.beginClosing()
        panelMotionController.snapTo(0f)
        ensurePanelGoneAndUnfocused()
        repository.setPanelExpanded(false)
        com.example.globalminusone.data.diagnostics.AppRuntimeLogStore.warn(
            com.example.globalminusone.data.diagnostics.RuntimeLogCategory.OVERLAY,
            "GHOST_PROGRESS_RESET",
            "检测到残留展开进度，已在 $reason 自动重置"
        )
        return true
    }

    private fun reconcileOverlayHealth(reason: String, refreshWindows: Boolean) {
        if (!initialized || windowCoordination.destroying) return
        val clearedGhost = clearGhostPanelProgressIfNeeded(reason)
        val serviceEnabled = repository.state.value.triggerConfig.serviceEnabled
        val canRun = serviceEnabled && Settings.canDrawOverlays(this)
        if (refreshWindows && canRun) {
            if (!overlayLayerSyncCoordinator.requestWindowReconcileSync() && clearedGhost) {
                updateTriggerViewsVisibility()
                publishRunningState()
            }
        } else if (clearedGhost) {
            updateTriggerViewsVisibility()
            publishRunningState()
        }
        if (reason == "user_present" && serviceEnabled &&
            GlobalAccessibilityService.instance == null && userPresentKeepAliveJob?.isActive != true
        ) {
            userPresentKeepAliveJob = launchAccessibilityKeepAlive(reason = "user_present")
        }
    }

    private fun windowsReady(): Boolean {
        val config = repository.state.value.triggerConfig
        return isOverlayCoreWindowsReady(
            windowHostReady = initialized && foregroundReady && !windowCoordination.destroying,
            panelRegistered = panelRegistered,
            serviceEnabled = config.serviceEnabled,
            canDrawOverlays = Settings.canDrawOverlays(this),
            triggerReady = triggerCoordinator.areTriggersReady(config)
        )
    }

    private fun publishRunningState() {
        repository.setOverlayServiceRunning(windowsReady())
    }

    private fun applyConfigurationRestoredRefresh(windowsAlreadySynced: Boolean = false) {
        activeSessionState.value = ActivePanelSession(anchor = activeAnchorState.value)
        if (!windowsAlreadySynced) {
            updateTriggerViews()
            updateSuspensionBallView()
        }
        updateEyeProtectionWindow()
        applyBlurSettings()
        if (!windowsAlreadySynced) {
            updateTriggerViewsVisibility()
            publishRunningState()
        }
    }

    private var inFlightPendingPodToken: Long = 0L

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action
        val pendingPodToken = intent?.getLongExtra(EXTRA_PENDING_POD_TOKEN, 0L) ?: 0L
        val triggerSpotId = intent?.getStringExtra(EXTRA_TRIGGER_SPOT_ID)?.takeIf { it.isNotBlank() }
        if (!lifecycleState.canAcceptStartCommand()) {
            clearPendingPanelPodOnFailure(pendingPodToken)
            OverlayStartOutcomeBus.publish(false)
            stopSelfResult(startId)
            return START_NOT_STICKY
        }
        val warmFastAction = action in WARM_FAST_ACTIONS
        val accepted = handleOverlayStart(
            startId = startId,
            shouldRun = action != ACTION_STOP &&
                repository.state.value.triggerConfig.serviceEnabled && Settings.canDrawOverlays(this),
            assertForeground = ::assertForeground,
            prepareWindows = {
                if (warmFastAction && initialized && windowsReady()) {
                    true
                } else {
                    val wasInitialized = initialized
                    initializeWindows()
                    if (wasInitialized) {
                        clearGhostPanelProgressIfNeeded("start_command")
                        // Reconcile real WM registration on every explicit/warm/sticky start.
                        recoverPanelWindow()
                    }
                    updateTriggerViews()
                    updateSuspensionBallView()
                    updateEyeProtectionWindow()
                    windowsReady()
                }
            },
            publishRunning = repository::setOverlayServiceRunning,
            stopById = ::stopSelfResult,
            onFailure = { failure -> logOverlayFailure("OVERLAY_START_WINDOW_FAIL", "Cannot start overlay windows", failure) }
        )
        OverlayStartOutcomeBus.publish(accepted)
        if (!accepted) {
            clearPendingPanelPodOnFailure(pendingPodToken)
            if (action != ACTION_STOP) {
                com.example.globalminusone.data.diagnostics.AppRuntimeLogStore.warn(
                    com.example.globalminusone.data.diagnostics.RuntimeLogCategory.OVERLAY,
                    "START_NOT_READY",
                    "悬浮窗启动未就绪(action=${action ?: "sticky"})"
                )
            }
            return START_NOT_STICKY
        }
        dispatchOverlayAction(action, pendingPodToken, triggerSpotId)
        return START_STICKY
    }

    private fun clearPendingPanelPodForToken(pendingPodToken: Long) {
        if (pendingPodToken > 0L && inFlightPendingPodToken == pendingPodToken) {
            inFlightPendingPodToken = 0L
        }
    }

    private fun clearPendingPanelPodOnFailure(pendingPodToken: Long) {
        clearPendingPanelPodForToken(pendingPodToken)
    }

    private fun dispatchOverlayAction(action: String?, pendingPodToken: Long = 0L, triggerSpotId: String? = null) {
        when (action) {
            ACTION_OPEN_PANEL -> animateOpenPanel(pendingPodToken = pendingPodToken)
            ACTION_CLOSE_PANEL -> animateClosePanel()
            ACTION_TOGGLE_PANEL -> {
                clearGhostPanelProgressIfNeeded("toggle_panel")
                if (openProgressState.floatValue > 0.3f) animateClosePanel() else animateOpenPanel()
            }
            ACTION_ENTER_EDIT_MODE -> launchEditModeOverlay()
            ACTION_OPEN_TRIGGER_ZONE_OVERLAY -> launchTriggerZoneOverlay(triggerSpotId)
            ACTION_REGION_SCREENSHOT, ACTION_SCREEN_ASSISTANT -> requestCapture(action)
            ACTION_BREENO_TOUCH -> startBreenoTouch()
            ACTION_START -> Unit
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (!initialized || windowCoordination.destroying) return
        accessibilityMouse?.exit()
        captureHost?.onConfigurationChanged()
        val isLandscape = newConfig.orientation == Configuration.ORIENTATION_LANDSCAPE
        val isLargeScreen = isLargeScreenConfiguration(newConfig)
        val isPanelOpenOrOpening = openProgressState.floatValue > 0f ||
            (panelWindowBinding.hasView && panelComposeView.visibility == View.VISIBLE)
        val shouldLandscapeAutoClose = OverlayVisibilityPolicy.shouldAutoClosePanelInLandscape(
            repository.state.value, isLandscape, isPanelOpenOrOpening, isLargeScreen
        )
        if (shouldAutoClosePanelDuringVisibilitySync(
                blacklistedOrAutoClose = shouldLandscapeAutoClose,
                panelVisibleNow = isPanelOpenOrOpening,
                panelClosing = windowCoordination.panelClosing,
                hasActiveEdgeDrag = triggerCoordinator.hasActiveEdgeDrag()
            )
        ) {
            animateClosePanel()
        }
        if (panelWindowBinding.hasView && panelComposeView.isOverlayWindowAttached()) {
            updatePanelLayoutSafely("PANEL_CONFIG_UPDATE_FAIL")
            panelComposeView.requestLayout()
            panelComposeView.invalidate()
        }
        if (::applicationWindows.isInitialized) applicationWindows.onConfigurationChanged()
        GlobalAccessibilityService.instance?.reevaluateActiveScenario()
        overlayLayerSyncCoordinator.requestConfigurationChangeSync {
            updateTriggerViews(newConfig)
            updateSuspensionBallView(newConfig)
            publishRunningState()
        }
    }

    override fun onDestroy() {
        val wasInitialized = initialized
        val wasForegroundReady = foregroundReady
        val wasPanelRegistered = panelRegistered
        val danglingPodToken = inFlightPendingPodToken
        inFlightPendingPodToken = 0L
        clearPendingPanelPodForToken(danglingPodToken)
        if (!lifecycleState.beginDestroy()) {
            super.onDestroy()
            return
        }
        windowCoordination.beginDestroying()
        triggerZoneLaunchCoordinator.clear()
        overlayLayerSyncCoordinator.cancel()
        accessibilityMouse?.exit()
        Log.d(TAG, "OverlayService onDestroy")
        AppRuntimeLogStore.info(
            RuntimeLogCategory.OVERLAY,
            "OVERLAY_DESTROY",
            "reason=onDestroy initialized=$wasInitialized foregroundReady=$wasForegroundReady panelRegistered=$wasPanelRegistered"
        )
        if (::repository.isInitialized) {
            repository.setOverlayServiceRunning(false)
            repository.setPanelExpanded(false)
            repository.flushPendingPersistenceAsync()
        }
        panelMotionController.cancel(resetVelocity = true)
        tempDisableJob?.cancel(); tempDisableJob = null
        userPresentKeepAliveJob?.cancel(); userPresentKeepAliveJob = null
        bootstrapKeepAliveJob?.cancel(); bootstrapKeepAliveJob = null
        iconPrewarmJob?.cancel(); iconPrewarmJob = null
        triggerPauseClock.clearSessionPause()
        systemReceivers?.unregisterAll()
        systemReceivers = null
        brightnessWindowHost?.destroy()
        brightnessWindowHost = null
        captureHost?.destroy()
        captureHost = null
        if (::systemController.isInitialized) {
            systemController.activeEmbeddedWindowBackHandler = null
        }
        if (::applicationWindows.isInitialized) applicationWindows.destroy()

        triggerCoordinator.removeAll()

        eyeProtectionWindowHost?.destroy()
        eyeProtectionWindowHost = null

        panelWindowHost.destroy()
        backRegistry.clear()
        if (::repository.isInitialized) {
            repository.updateOverlayLayerStatus(OverlayLayerStatus())
        }

        powerGuard?.destroy()
        powerGuard = null
        scenarioConditionMonitor?.destroy()
        scenarioConditionMonitor = null
        if (::widgetHostManager.isInitialized) widgetHostManager.stopListening()

        if (::systemController.isInitialized) {
            systemController.release()
        }

        serviceScope.cancel()
        lifecycleState.markDestroyed()
        super.onDestroy()
    }

    // --- 状态与前台包名监听 ---
    private fun observeRepository(startedJobs: MutableList<Job>) {
        startedJobs += serviceScope.launch {
            repository.persistedDiskRevision.collectWhileActive({ windowCoordination.destroying }) { rev ->
                widgetReconciler?.onDiskRevisionCommitted(
                    rev, repository.committedDiskWidgetIds(), repository.retainedWidgetIdsForHost()
                )
            }
        }
        startedJobs += serviceScope.launch {
            var previous: com.example.globalminusone.data.GlobalMinusOneState? = null
            var retainedWidgetIds = repository.retainedWidgetIdsForHost()
            repository.state.collectWhileActive({ windowCoordination.destroying }) { current ->
                val currentRetainedWidgetIds = repository.retainedWidgetIdsForHost()
                if (currentRetainedWidgetIds != retainedWidgetIds) {
                    widgetReconciler?.onMemoryRetainedChanged(
                        retainedWidgetIds, currentRetainedWidgetIds, repository.currentPersistenceRevision()
                    )
                    retainedWidgetIds = currentRetainedWidgetIds
                }
                powerGuard?.syncWidgetPresence()
                val prev = previous
                val changes = overlayUpdates(prev, current)
                val overlayLayerChanged = prev != null &&
                    prev.advancedConfig.highestOverlayLevel != current.advancedConfig.highestOverlayLevel
                if (overlayLayerChanged) {
                    if (!overlayLayerSyncCoordinator.requestWindowReconcileSync(resetFailures = true) &&
                        !windowCoordination.destroying && !triggerCoordinator.hasActiveEdgeDrag()
                    ) {
                        resetAccessibilityLayerFailures()
                        if (panelWindowBinding.hasParams) recoverPanelWindow()
                        updateTriggerViews()
                        updateSuspensionBallView()
                    }
                }
                if (changes.triggers) scenarioConditionMonitor?.syncRules(current)
                if (changes.triggers && !overlayLayerChanged) {
                    if (!overlayLayerSyncCoordinator.requestTriggerSync() &&
                        !windowCoordination.destroying && !triggerCoordinator.hasActiveEdgeDrag()
                    ) {
                        updateTriggerViews()
                    }
                    checkTempDisabled()
                } else if (changes.triggers) {
                    checkTempDisabled()
                }
                if (changes.ball && !overlayLayerChanged) {
                    if (!overlayLayerSyncCoordinator.requestBallSync() &&
                        !windowCoordination.destroying && !triggerCoordinator.hasActiveEdgeDrag()
                    ) {
                        updateSuspensionBallView()
                    }
                }
                if (changes.eye) updateEyeProtectionWindow()
                if (changes.blur) applyBlurSettings()
                if (changes.visibility) updateTriggerViewsVisibility()
                if (prev == null || prev.pages != current.pages ||
                    prev.appAppearanceOverrides != current.appAppearanceOverrides
                ) {
                    val snapshotPages = current.pages
                    val snapshotOverrides = current.appAppearanceOverrides
                    val snapshotRevisions = repository.imageAccessRevisions.value
                    iconPrewarmJob?.cancel()
                    iconPrewarmJob = serviceScope.launch(Dispatchers.IO) {
                        runCatchingCancellable {
                            val iconAssets = collectPanelIconAssetTargets(snapshotPages, snapshotOverrides)
                            AppAndIntentLauncher.syncPinnedPackages(iconAssets.packages)
                            coroutineScope {
                                if (iconAssets.iconUris.isNotEmpty()) {
                                    launch {
                                        overlayHostBridgeOrNull()?.prewarmUserIcons(
                                            applicationContext,
                                            iconAssets.iconUris,
                                            snapshotRevisions
                                        )
                                    }
                                }
                                if (iconAssets.packages.isNotEmpty()) {
                                    launch { AppAndIntentLauncher.prewarmPackages(applicationContext, iconAssets.packages) }
                                }
                            }
                        }.onFailure { failure ->
                            AppRuntimeLogStore.warn(
                                RuntimeLogCategory.OVERLAY,
                                "ICON_PREWARM_FAIL",
                                "${failure.javaClass.simpleName}: ${failure.message.orEmpty().take(120)}"
                            )
                        }
                    }
                }
                publishRunningState()
                previous = current
            }
        }
        startedJobs += serviceScope.launch {
            var lastRestoreGen = repository.configurationRestoreGeneration.value
            repository.configurationRestoreGeneration.collectWhileActive({ windowCoordination.destroying }) { gen ->
                if (gen != lastRestoreGen && initialized && panelWindowBinding.hasParams) {
                    lastRestoreGen = gen
                    overlayLayerSyncCoordinator.requestConfigurationRestoreSync()
                }
            }
        }
        startedJobs += serviceScope.launch {
            var lastNarrowEdge = false
            repository.currentForegroundPackage.collectWhileActive({ windowCoordination.destroying }) { pkg ->
                systemController.onForegroundPackageChanged(pkg)
                val st = repository.state.value
                val narrowNow = resolveScenarioTriggerProtection(
                    st, pkg, ScenarioConditionMonitor.readSignalsIfNeeded(this@OverlayService, st, pkg)
                ).narrowEdgeWidth
                if (narrowNow != lastNarrowEdge) {
                    lastNarrowEdge = narrowNow
                    if (!overlayLayerSyncCoordinator.requestNarrowEdgeTriggerSync()) updateTriggerViewsVisibility()
                } else updateTriggerViewsVisibility()
            }
        }
    }

    private fun checkTempDisabled() {
        if (windowCoordination.destroying) return
        val until = repository.state.value.triggerConfig.tempDisabledUntilMs
        val status = triggerPauseClock.evaluate(until, System.currentTimeMillis(), android.os.SystemClock.elapsedRealtime())
        if (!status.paused) {
            tempDisableJob?.cancel()
            tempDisableJob = null
            if (until > 0L) repository.resumeTriggerNow()
            return
        }
        tempDisableJob?.cancel()
        tempDisableJob = serviceScope.launch { awaitTempDisableExpiry() }
    }

    private suspend fun awaitTempDisableExpiry() {
        while (!windowCoordination.destroying) {
            val cur = triggerPauseClock.evaluate(
                repository.state.value.triggerConfig.tempDisabledUntilMs,
                System.currentTimeMillis(),
                android.os.SystemClock.elapsedRealtime()
            )
            if (!cur.paused) break
            delay(cur.remainingMs.coerceAtLeast(100L))
        }
        if (windowCoordination.destroying) return
        if (repository.state.value.triggerConfig.tempDisabledUntilMs > 0L) repository.resumeTriggerNow()
        updateTriggerViewsVisibility()
    }

    // --- 全局护眼滤镜窗口 ---

    private fun updateEyeProtectionWindow() {
        val advanced = repository.state.value.advancedConfig
        eyeProtectionWindowHost?.sync(
            enabled = advanced.eyeProtectionEnabled,
            colorArgb = advanced.eyeProtectionColorHex.toInt(),
            authorizationPending = windowCoordination.authorizationPending
        )
    }

    // --- 全屏负一屏面板宿主窗口 ---

    private fun setupPanelOverlayWindow() {
        panelWindowBinding.configure(
            defaultManager = windowManager,
            initialParams = createPanelWindowInitialParams(),
            factory = PanelWindowFactory { targetType, targetManager, freshParams ->
                buildPanelWindowInstance(targetType, targetManager, freshParams)
            }
        )
        applyBlurSettings(updateLayout = false)
        recoverPanelWindow()
    }

    private fun buildPanelWindowInstance(
        targetType: Int,
        targetManager: WindowManager,
        freshParams: WindowManager.LayoutParams
    ): PanelWindowInstance {
        val windowContext = if (targetType == WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY) {
            activeAccessibilityTarget?.takeIf { it.windowManager === targetManager }?.context ?: this
        } else this
        var clearHostInputFocus: (() -> Unit)? = null
        val inputHost = object : PanelInputHost {
            override val remoteOwnsInput: Boolean get() = windowCoordination.remoteOwnsInput
            override val authorizationPending: Boolean get() = windowCoordination.authorizationPending
            override fun hideHostIme(windowToken: IBinder?) {
                (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager).hideSoftInputFromWindow(windowToken, 0)
            }
            override fun clearComposeInputFocus() { clearHostInputFocus?.invoke() }
            override fun handleContentBack(): Boolean = backRegistry.dispatchBack()
            override fun animateClosePanel() = this@OverlayService.animateClosePanel()
        }
        val mountSpec = OverlayPanelMountSpec(
            repository = repository,
            systemController = systemController,
            widgetHostManager = widgetHostManager,
            openProgressProvider = { openProgressState.floatValue },
            activeSideProvider = { activeSideState.value },
            activeAnchorProvider = { activeAnchorState.value },
            activeSessionProvider = { activeSessionState.value },
            openSessionTokenProvider = { openSessionTokenState.intValue },
            triggerZoneRequestTokenProvider = { pendingTriggerZoneRequestState.value?.token ?: 0 },
            triggerZoneTargetSpotIdProvider = { pendingTriggerZoneRequestState.value?.spotId },
            onConsumeTriggerZoneRequest = { token -> triggerZoneLaunchCoordinator.consume(token) },
            onBindClearInputFocus = { clearAction -> clearHostInputFocus = clearAction },
            onDragCloseProgress = { progress -> panelMotionController.setDragProgress(progress) },
            onSettleDragClose = { shouldClose, velocityProg ->
                if (shouldClose) animateClosePanel(velocityProg)
                else animateOpenPanelAnchor(activeAnchorState.value, velocityProg)
            },
            onOpenEmbeddedApplication = { component, label ->
                applicationWindows.open(component, label)
                animateClosePanel()
            },
            onBrowserHostInputAllowed = { allowed -> setBrowserInputOwner(!allowed) },
            onFloatingWorkspaceInputMode = { active -> setFloatingWorkspaceInputMode(active) },
            onRequestClose = { animateClosePanel() },
            onOpenMainApp = { openMainApp(); animateClosePanel() },
            onRequestBindWidget = { request ->
                animateClosePanel()
                openWidgetPicker(request)
            }
        )
        return createPanelWindowInstance(windowContext, freshParams, inputHost) { composeView ->
            requireOverlayHostBridge().mountMainPanel(composeView, mountSpec, backRegistry)
        }
    }

    private fun resetAccessibilityLayerFailures() {
        panelWindowHost.resetAccessibilityFailure()
        triggerCoordinator.resetAccessibilityLayerFailures()
    }

    private fun recoverPanelWindow() {
        val target = resolveAccessibilityWindowTarget(applicationInfo.theme)
        activeAccessibilityTarget = target
        try {
            panelWindowHost.recover(
                highestOverlay = repository.state.value.advancedConfig.highestOverlayLevel,
                accessibilityAvailable = target != null,
                resolveAccessibilityManager = { target?.windowManager }
            )
        } finally {
            activeAccessibilityTarget = null
        }
        applyBlurSettings(updateLayout = false)
        if (panelWindowBinding.hasView && panelComposeView.isOverlayWindowAttached()) {
            updatePanelLayoutSafely("PANEL_RECOVER_UPDATE_FAIL")
            panelComposeView.requestLayout()
            panelComposeView.invalidate()
        }
        val hiddenAfterRecover = !panelWindowBinding.hasView || panelComposeView.visibility != View.VISIBLE
        if (hiddenAfterRecover) {
            triggerZoneLaunchCoordinator.clear()
            if (openProgressState.floatValue > 0f) {
                panelMotionController.snapTo(0f)
                repository.setPanelExpanded(false)
            }
        }
        publishOverlayLayerStatus()
    }

    private fun publishOverlayLayerStatus() {
        if (!::repository.isInitialized) return
        triggerCoordinator.publishOverlayLayerStatus()
    }

    private fun setFloatingWorkspaceInputMode(active: Boolean) {
        if (!panelWindowBinding.hasParams) return
        // API 30+ supplies IME insets even with ADJUST_NOTHING. Floating windows
        // already avoid those insets themselves; platform resize/pan would move
        // the shared host a second time and can leave its title above the screen.
        // Older releases retain RESIZE so their IME inset compatibility works.
        @Suppress("DEPRECATION")
        val adjustment = if (active && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING
        } else WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
        val previousMode = panelParams.softInputMode
        val mode = replaceWindowInputAdjustment(
            previousMode, WindowManager.LayoutParams.SOFT_INPUT_MASK_ADJUST, adjustment
        )
        if (previousMode == mode) return
        panelParams.softInputMode = mode
        if (!panelWindowBinding.hasView || !panelComposeView.isOverlayWindowAttached()) return
        try {
            panelWindowBinding.updateLayout()
        } catch (failure: Exception) {
            panelParams.softInputMode = previousMode
            logOverlayFailure("PANEL_WORKSPACE_IME_FAIL", "Cannot update floating workspace input mode", failure)
        }
    }

    private fun applyBlurSettings(updateLayout: Boolean = true): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || !panelWindowBinding.hasParams) return false
        val targetRadius = PanelWindowBlurPolicy.effectiveBlurRadius(
            configuredRadius = repository.state.value.themeConfig.backgroundBlurRadius,
            authorizationPending = windowCoordination.authorizationPending,
            panelVisible = panelWindowBinding.hasView && panelComposeView.visibility == View.VISIBLE,
            panelClosing = windowCoordination.panelClosing,
            openProgress = openProgressState.floatValue
        )
        val previousFlags = panelParams.flags
        val previousRadius = panelParams.blurBehindRadius
        if (targetRadius > 0) {
            panelParams.flags = panelParams.flags or WindowManager.LayoutParams.FLAG_BLUR_BEHIND
            panelParams.blurBehindRadius = targetRadius
        } else {
            panelParams.flags = panelParams.flags and WindowManager.LayoutParams.FLAG_BLUR_BEHIND.inv()
            panelParams.blurBehindRadius = 0
        }
        val changed = panelParams.flags != previousFlags || panelParams.blurBehindRadius != previousRadius
        val panelAttached = panelRegistered && panelWindowBinding.hasView && panelComposeView.isOverlayWindowAttached()
        if (updateLayout && changed && panelAttached) {
            updatePanelLayoutSafely("PANEL_BLUR_UPDATE_FAIL")
        }
        return changed
    }

    private fun updatePanelLayoutSafely(errorCode: String): Boolean {
        val failure = runCatching { panelWindowBinding.updateLayout() }.exceptionOrNull() ?: return true
        if (failure is Error) throw failure
        if (failure is IllegalArgumentException) return false
        AppRuntimeLogStore.warn(
            RuntimeLogCategory.OVERLAY,
            errorCode,
            "${failure.javaClass.simpleName}: ${failure.message.orEmpty().take(120)}"
        )
        return false
    }

    private fun logOverlayFailure(code: String, message: String, failure: Throwable?) {
        val detail = if (failure != null) {
            "$message (${failure.javaClass.simpleName}: ${failure.message.orEmpty().take(100)})"
        } else {
            message
        }
        AppRuntimeLogStore.warn(RuntimeLogCategory.OVERLAY, code, detail)
    }

    private fun getScreenSize(): Pair<Int, Int> {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = windowManager.currentWindowMetrics.bounds
            Pair(bounds.width(), bounds.height())
        } else {
            @Suppress("DEPRECATION")
            val dm = resources.displayMetrics
            Pair(dm.widthPixels, dm.heightPixels)
        }
    }

    private val panelFocusBlurSyncTarget = object : PanelFocusBlurSyncTarget {
        override val hasView: Boolean get() = panelWindowBinding.hasView
        override val isAttached: Boolean get() = panelComposeView.isOverlayWindowAttached()
        override val isViewVisible: Boolean get() = panelComposeView.visibility == View.VISIBLE
        override val openProgress: Float get() = openProgressState.floatValue
        override var windowFlags: Int
            get() = panelParams.flags
            set(value) { panelParams.flags = value }
        override val supportsBlur: Boolean get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
        override var blurBehindRadius: Int
            get() = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) panelParams.blurBehindRadius else 0
            set(value) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) panelParams.blurBehindRadius = value
            }
        override val hasFocus: Boolean get() = panelComposeView.hasFocus()
        override fun applyBlurWithoutLayout(): Boolean = applyBlurSettings(updateLayout = false)
        override fun updateLayout() { panelWindowBinding.updateLayout() }
        override fun requestFocus() { panelComposeView.requestFocus() }
        override fun onUpdateFailure(focusChanged: Boolean, failure: Throwable) {
            if (focusChanged) {
                logOverlayFailure("PANEL_FOCUS_RESTORE_FAIL", "Cannot restore browser host input window", failure)
                Toast.makeText(this@OverlayService, "无法激活输入窗口，请关闭浏览窗口后重试", Toast.LENGTH_SHORT).show()
            } else {
                logOverlayFailure("PANEL_LAYOUT_SYNC_FAIL", "Cannot sync panel layout attributes", failure)
            }
        }
    }

    fun ensurePanelFocusableForInput(): Boolean =
        syncPanelFocusAndBlur(updateFocus = true, updateBlur = false)

    private fun syncPanelFocusAndBlur(
        updateFocus: Boolean = true,
        updateBlur: Boolean = true,
        forceLayoutUpdate: Boolean = false
    ): Boolean = syncPanelFocusAndBlurState(
        coordination = windowCoordination,
        target = panelFocusBlurSyncTarget,
        updateFocus = updateFocus,
        updateBlur = updateBlur,
        forceLayoutUpdate = forceLayoutUpdate
    )

    private fun setBrowserInputOwner(ownsInput: Boolean) {
        val previousOwner = windowCoordination.remoteOwnsInput
        windowCoordination.setRemoteInputOwner(ownsInput)
        if (!panelWindowBinding.hasView) return
        if (!ownsInput) {
            if (windowCoordination.canRestoreHostFocus(panelComposeView.visibility == View.VISIBLE, openProgressState.floatValue)) {
                if (!ensurePanelFocusableForInput()) {
                    windowCoordination.setRemoteInputOwner(previousOwner)
                }
            }
            return
        }
        // A focusable host steals the IME before the forwarded key DOWN reaches
        // Chrome. Keep all window controls touchable, but let Chrome own input.
        val flags = windowCoordination.resolvePanelWindowFlags(panelParams.flags)
        if (panelParams.flags != flags) {
            val previousFlags = panelParams.flags
            panelParams.flags = flags
            try {
                if (panelComposeView.isOverlayWindowAttached()) panelWindowBinding.updateLayout()
            } catch (failure: Exception) {
                panelParams.flags = previousFlags
                windowCoordination.setRemoteInputOwner(previousOwner)
                logOverlayFailure("PANEL_BROWSER_INPUT_FAIL", "Cannot transfer browser input ownership", failure)
                Toast.makeText(this, "无法切换 Chrome 输入窗口，请断开后重试", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun setExternalAuthorizationPending(pending: Boolean) {
        val initialAlpha = if (panelWindowBinding.hasParams) panelParams.alpha else 1f
        if (!windowCoordination.transitionAuthorization(pending, initialAlpha)) return
        // Detaching the panel during service teardown stops the Surface and calls
        // back here. Never recreate an auxiliary window during teardown.
        if (windowCoordination.destroying) return
        if (::applicationWindows.isInitialized) applicationWindows.setAuthorizationUiHidden(pending)
        if (panelWindowBinding.hasParams) {
            panelParams.alpha = if (pending) 0f else windowCoordination.authorizationAlpha
            panelParams.flags = windowCoordination.resolvePanelWindowFlags(panelParams.flags)
        }
        // Even a small trigger outside the dialog can mark a permission touch as
        // partially obscured. The filter also owns a separate full-screen window.
        // Only the panel must retain its Surface; auxiliary windows may be GONE.
        updateTriggerViewsVisibility()
        updateEyeProtectionWindow()
        if (::systemController.isInitialized) {
            brightnessWindowHost?.apply(systemController.overlayBrightnessOverride.value)
        }
        if (!panelWindowBinding.hasView) return
        if (!pending && windowCoordination.canRestoreHostFocus(
                panelComposeView.visibility == View.VISIBLE, openProgressState.floatValue
            )
        ) {
            syncPanelFocusAndBlur(forceLayoutUpdate = true)
        } else {
            applyBlurSettings(updateLayout = false)
            if (panelComposeView.isOverlayWindowAttached()) updatePanelLayoutSafely("PANEL_AUTH_UPDATE_FAIL")
        }
    }

    private val panelHiddenResetTarget = object : PanelHiddenResetTarget {
        override val hasView: Boolean get() = panelWindowBinding.hasView
        override var windowFlags: Int
            get() = panelParams.flags
            set(value) { panelParams.flags = value }
        override val isViewVisible: Boolean get() = panelComposeView.visibility != View.GONE
        override fun clearFocusAndHideView() {
            if (panelComposeView.hasFocus()) panelComposeView.clearFocus()
            panelComposeView.visibility = View.GONE
        }
        override fun resetRefreshRateHint(): Boolean =
            applyPanelRefreshRateHint(panelParams, active = false, maxRefreshRate = 0f)
        override fun resetBlur(): Boolean = applyBlurSettings(updateLayout = false)
        override fun commitLayout() { updatePanelLayoutSafely("PANEL_HIDE_UPDATE_FAIL") }
        override fun onPowerGuardHidden() { powerGuard?.onPanelExpandedChanged(false) }
    }

    private fun ensurePanelGoneAndUnfocused() {
        triggerZoneLaunchCoordinator.clear()
        applyPanelHiddenWindowState(windowCoordination, panelHiddenResetTarget)
    }

    private fun rollbackFailedPanelOpen() {
        panelMotionController.snapTo(0f)
        ensurePanelGoneAndUnfocused()
    }

    private fun applyPreparedPanelWindowParams(maxHz: Float): Boolean {
        if (panelComposeView.visibility != View.VISIBLE) panelComposeView.visibility = View.VISIBLE
        val flags = windowCoordination.resolvePanelWindowFlags(panelParams.flags)
        val flagsChanged = panelParams.flags != flags
        panelParams.flags = flags
        val refreshChanged = applyPanelRefreshRateHint(panelParams, active = true, maxRefreshRate = maxHz)
        val blurChanged = applyBlurSettings(updateLayout = false)
        return flagsChanged || blurChanged || refreshChanged
    }

    private fun recoverAndReapplyPreparedPanel(forEdgeDrag: Boolean, maxHz: Float, failure: Exception): Boolean {
        AppRuntimeLogStore.warn(
            RuntimeLogCategory.OVERLAY,
            "PANEL_PREPARE_UPDATE_FAIL",
            "forEdgeDrag=$forEdgeDrag ${failure.javaClass.simpleName}: ${failure.message.orEmpty().take(120)}"
        )
        recoverPanelWindow()
        if (!panelRegistered || !panelWindowBinding.hasView) {
            rollbackFailedPanelOpen()
            repository.setPanelExpanded(false)
            return false
        }
        applyPreparedPanelWindowParams(maxHz)
        if (!updatePanelLayoutSafely("PANEL_PREPARE_RETRY_FAIL")) {
            rollbackFailedPanelOpen()
            repository.setPanelExpanded(false)
            syncTriggerAfterPanelPrepare(
                forEdgeDrag = forEdgeDrag,
                windowRecovered = true,
                prepareSucceeded = false,
                coordinator = overlayLayerSyncCoordinator
            )
            return false
        }
        syncTriggerAfterPanelPrepare(
            forEdgeDrag = forEdgeDrag,
            windowRecovered = true,
            prepareSucceeded = true,
            coordinator = overlayLayerSyncCoordinator
        )
        return true
    }

    private fun preparePanelForDragging(forEdgeDrag: Boolean = false): Boolean {
        openSessionTokenState.intValue += 1
        val st = repository.state.value
        val fg = repository.currentForegroundPackage.value
        val sig = ScenarioConditionMonitor.readSignalsIfNeeded(this, st, fg)
        resolvePanelOpenTarget(st, fg, sig)?.let {
            if (it.pageIndex != st.currentPageIndex) repository.setCurrentPageIndex(it.pageIndex)
        }
        panelMotionController.cancel(resetVelocity = false)
        if (forEdgeDrag) windowCoordination.beginEdgeDrag() else windowCoordination.beginOpening()
        val needsRecover = !panelRegistered || !panelWindowBinding.hasView || !panelComposeView.isOverlayWindowAttached()
        if (needsRecover) recoverPanelWindow()
        if (!panelRegistered || !panelWindowBinding.hasView) {
            rollbackFailedPanelOpen()
            repository.setPanelExpanded(false)
            return false
        }
        val maxHz = resolveDisplayMaxRefreshRate(this)
        if (applyPreparedPanelWindowParams(maxHz)) {
            return try {
                panelWindowBinding.updateLayout()
                syncTriggerAfterPanelPrepare(
                    forEdgeDrag = forEdgeDrag,
                    windowRecovered = needsRecover,
                    prepareSucceeded = true,
                    coordinator = overlayLayerSyncCoordinator
                )
                true
            } catch (failure: Exception) {
                recoverAndReapplyPreparedPanel(forEdgeDrag, maxHz, failure)
            }
        }
        syncTriggerAfterPanelPrepare(
            forEdgeDrag = forEdgeDrag,
            windowRecovered = needsRecover,
            prepareSucceeded = true,
            coordinator = overlayLayerSyncCoordinator
        )
        return true
    }

    private fun resolveTriggerOpenAnchor(position: TriggerPosition, action: GestureAction? = null): PanelAnchor =
        OverlayVisibilityPolicy.resolveTriggerOpenAnchor(
            showSideMode = repository.state.value.triggerConfig.defaultShowSide,
            position = position,
            action = action,
            currentActiveAnchor = activeAnchorState.value
        )

    private fun setActivePanelAnchor(anchor: PanelAnchor) {
        activeAnchorState.value = anchor
        activeSideState.value = anchor.toLegacyTriggerSide(activeSideState.value)
    }

    private fun setActivePanelSession(session: ActivePanelSession) {
        activeSessionState.value = session
        setActivePanelAnchor(session.anchor)
    }

    private fun isPanelVisibleOrOpening(): Boolean =
        openProgressState.floatValue > 0.01f ||
            (panelWindowBinding.hasView && panelComposeView.visibility == View.VISIBLE)

    private fun launchEditModeOverlay() {
        val st = repository.state.value
        if (st.advancedConfig.layoutLocked) {
            Toast.makeText(this, "布局已锁定，请先解锁后再进入编辑模式", Toast.LENGTH_SHORT).show()
            return
        }
        if (OverlayVisibilityPolicy.isBlacklisted(st, repository.currentForegroundPackage.value)) {
            updateTriggerViewsVisibility()
            return
        }
        val wasEditing = st.editMode
        val wasOpen = isPanelVisibleOrOpening()
        var enteredHere = false
        val opened = animateOpenPanel(
            onOpenRollback = {
                if (enteredHere) {
                    enteredHere = false
                    if (!repository.hasPanelEditChanges()) repository.finishPanelEdit(save = false)
                }
            }
        )
        if (!opened) return
        if (!wasEditing) {
            if (!repository.setEditMode(true)) {
                if (!wasOpen) animateClosePanel()
                Toast.makeText(this, "进入编辑模式失败，请检查布局锁定后重试", Toast.LENGTH_SHORT).show()
                return
            }
            enteredHere = true
        }
    }

    private fun launchTriggerZoneOverlay(triggerSpotId: String?) {
        val st = repository.state.value
        val blacklisted = OverlayVisibilityPolicy.isBlacklisted(st, repository.currentForegroundPackage.value)
        val outcome = triggerZoneLaunchCoordinator.launch(
            spotId = triggerSpotId,
            layoutLocked = st.advancedConfig.layoutLocked,
            blacklisted = blacklisted,
            wasAlreadyEditing = st.editMode,
            wasPanelAlreadyOpen = isPanelVisibleOrOpening(),
            openPanel = { onRollback -> animateOpenPanel(onOpenRollback = onRollback) },
            enterEditMode = { repository.setEditMode(true) },
            rollbackEditMode = {
                if (!repository.hasPanelEditChanges()) {
                    repository.finishPanelEdit(save = false)
                }
            },
            closePanelIfRejected = { animateClosePanel() }
        )
        when (outcome) {
            TriggerZoneLaunchOutcome.LAUNCHED -> Unit
            TriggerZoneLaunchOutcome.BLOCKED_LAYOUT_LOCKED ->
                Toast.makeText(this, "布局已锁定，请先解锁后再拖拽调整触发区", Toast.LENGTH_SHORT).show()
            TriggerZoneLaunchOutcome.BLOCKED_BLACKLISTED -> {
                updateTriggerViewsVisibility()
                Toast.makeText(this, "当前应用在屏蔽名单中，无法打开实屏触发区编辑", Toast.LENGTH_SHORT).show()
            }
            TriggerZoneLaunchOutcome.PANEL_OPEN_FAILED -> {
                updateTriggerViewsVisibility()
                Toast.makeText(this, "未能拉起实屏触发区定位层，请稍后重试", Toast.LENGTH_SHORT).show()
            }
            TriggerZoneLaunchOutcome.EDIT_MODE_REJECTED ->
                Toast.makeText(this, "进入编辑模式失败，请检查布局锁定后重试", Toast.LENGTH_SHORT).show()
        }
    }

    fun animateOpenPanel(
        side: TriggerSide? = null,
        initialVelocity: Float = 0f,
        pendingPodToken: Long = 0L,
        onOpenRollback: (() -> Unit)? = null
    ): Boolean {
        if (OverlayVisibilityPolicy.isBlacklisted(repository.state.value, repository.currentForegroundPackage.value)) {
            clearPendingPanelPodOnFailure(pendingPodToken)
            updateTriggerViewsVisibility()
            return false
        }
        val resolvedAnchor = side?.let(PanelAnchor::fromTriggerSide)
            ?: resolveTriggerOpenAnchor(repository.state.value.triggerConfig.triggerPosition)
        activeSessionState.value = ActivePanelSession(anchor = resolvedAnchor)
        openSessionTokenState.intValue += 1
        return animateOpenPanelAnchor(resolvedAnchor, initialVelocity, pendingPodToken, onOpenRollback)
    }

    fun animateOpenPanelSession(session: ActivePanelSession, initialVelocity: Float = 0f) {
        if (OverlayVisibilityPolicy.isBlacklisted(repository.state.value, repository.currentForegroundPackage.value)) {
            updateTriggerViewsVisibility()
            return
        }
        setActivePanelSession(session)
        openSessionTokenState.intValue += 1
        animateOpenPanelAnchor(session.anchor, initialVelocity)
    }

    fun animateOpenPanelAnchor(
        anchor: PanelAnchor,
        initialVelocity: Float = 0f,
        pendingPodToken: Long = 0L,
        onOpenRollback: (() -> Unit)? = null
    ): Boolean {
        if (OverlayVisibilityPolicy.isBlacklisted(repository.state.value, repository.currentForegroundPackage.value)) {
            clearPendingPanelPodOnFailure(pendingPodToken)
            updateTriggerViewsVisibility()
            return false
        }
        setActivePanelAnchor(anchor)
        if (!preparePanelForDragging()) {
            clearPendingPanelPodOnFailure(pendingPodToken)
            updateTriggerViewsVisibility()
            return false
        }
        if (pendingPodToken > 0L) {
            inFlightPendingPodToken = pendingPodToken
        }

        panelMotionController.animateTo(
            target = 1f,
            initialVelocity = initialVelocity,
            animationDurationMs = repository.state.value.themeConfig.resolvedPanelOpenCloseMs(),
            closing = false
        ) {
            settlePanelOpenAnimationEnd(
                coordination = windowCoordination,
                panelReady = panelRegistered && panelWindowBinding.hasView,
                syncFocusAndBlur = { syncPanelFocusAndBlur() },
                rollbackToHidden = {
                    clearPendingPanelPodOnFailure(pendingPodToken)
                    rollbackFailedPanelOpen()
                    onOpenRollback?.invoke()
                },
                setPanelExpanded = { repository.setPanelExpanded(it) },
                onPowerGuardExpanded = { powerGuard?.onPanelExpandedChanged(it) },
                updateTriggerViewsVisibility = { updateTriggerViewsVisibility() }
            )
        }
        return true
    }

    fun animateClosePanel(initialVelocity: Float = 0f) {
        triggerZoneLaunchCoordinator.clear()
        windowCoordination.beginClosing()
        if (panelWindowBinding.hasParams) {
            panelParams.flags = windowCoordination.resolvePanelWindowFlags(panelParams.flags)
            applyBlurSettings(updateLayout = false)
            updatePanelLayoutSafely("PANEL_CLOSE_UPDATE_FAIL")
        }

        val finishClose = {
            ensurePanelGoneAndUnfocused()
            repository.setPanelExpanded(false)
            updateTriggerViewsVisibility()
        }
        val start = panelMotionController.currentProgress
        if (start <= 0.01f && initialVelocity <= 0.05f) {
            panelMotionController.snapTo(0f)
            finishClose()
            return
        }
        panelMotionController.animateTo(
            target = 0f,
            initialVelocity = initialVelocity,
            animationDurationMs = repository.state.value.themeConfig.resolvedPanelOpenCloseMs(),
            closing = true,
            onEnd = finishClose
        )
    }

    private fun openMainApp(openScreen: String? = null) {
        val handled = activityEntryRequestsOrNull()?.openMainSettings(openScreen = openScreen, forceSettings = true)
        if (handled == null) {
            AppAndIntentLauncher.launchMainSettings(this, openScreen)
        }
    }

    private val captureHostCallbacks = object : OverlayCaptureHostCallbacks {
        override fun isServiceReadyForCapture(): Boolean =
            initialized && !windowCoordination.destroying && foregroundReady &&
                repository.state.value.triggerConfig.serviceEnabled

        override fun isServiceActive(): Boolean = initialized && !windowCoordination.destroying

        override fun isDestroying(): Boolean = windowCoordination.destroying

        override fun isPanelVisible(): Boolean =
            panelWindowBinding.hasView && panelComposeView.visibility == View.VISIBLE

        override fun getScreenSize(): Pair<Int, Int> = this@OverlayService.getScreenSize()

        override fun closePanelImmediatelyForCapture(): Boolean =
            this@OverlayService.closePanelImmediatelyForCapture()

        override fun collectFloatingOrbObstructions(): List<com.example.globalminusone.screenassistant.ExtractedSubImageCandidate> =
            triggerCoordinator.collectFloatingOrbObstructions()

        override fun hideEyeProtectionForCapture(): Boolean =
            eyeProtectionWindowHost?.hideForCapture() == true

        override fun restoreEyeProtectionAfterCapture() {
            eyeProtectionWindowHost?.restoreAfterCapture(
                enabled = repository.state.value.advancedConfig.eyeProtectionEnabled,
                authorizationPending = windowCoordination.authorizationPending
            )
        }

        override fun updateTriggerViewsVisibility() = this@OverlayService.updateTriggerViewsVisibility()

        override fun promptAccessibilityPermission() = systemController.promptAccessibilityPermission()

        override fun animateClosePanel() = this@OverlayService.animateClosePanel()
    }

    /** The panel already runs in this service. Keep its capture requests in the same lifecycle. */
    internal fun requestCapture(action: String): Boolean = captureHost?.requestCapture(action) ?: run {
        Toast.makeText(this, "悬浮服务尚未就绪，请重新打开面板后重试", Toast.LENGTH_SHORT).show()
        false
    }

    private fun startBreenoTouch() {
        captureHost?.startBreenoTouch()
    }

    private fun closePanelImmediatelyForCapture(): Boolean {
        val wasVisible = (panelWindowBinding.hasView && panelComposeView.visibility == View.VISIBLE) ||
            openProgressState.floatValue > 0.01f
        if (!wasVisible) return false
        windowCoordination.beginClosing()
        panelMotionController.snapTo(0f)
        if (panelWindowBinding.hasView) {
            ensurePanelGoneAndUnfocused()
        }
        repository.setPanelExpanded(false)
        updateTriggerViewsVisibility()
        return true
    }

    private fun openWidgetPicker(request: WidgetPickerRequest) {
        val launched = activityEntryRequestsOrNull()?.openWidgetPicker(request) ?: false
        if (!launched) {
            logOverlayFailure("WIDGET_PICKER_HOST_FAIL", "Failed to launch widget picker for page=${request.pageId}", null)
        }
    }

    // --- 边缘手势触发条 & 悬浮球协调器 (TriggerOverlayCoordinator) ---

    private fun updateTriggerViews(configOverride: Configuration? = null) =
        triggerCoordinator.updateTriggerViews(configOverride)

    private fun updateSuspensionBallView(configOverride: Configuration? = null) =
        triggerCoordinator.updateSuspensionBallView(configOverride)

    private fun updateTriggerViewsVisibility(configOverride: Configuration? = null) =
        triggerCoordinator.updateTriggerViewsVisibility(configOverride)

    private val triggerCoordinatorHost = object : TriggerOverlayCoordinatorHost {
        override val serviceContext: Context get() = this@OverlayService
        override val windowManager: WindowManager get() = this@OverlayService.windowManager
        override val repository: MinusOneRepository get() = this@OverlayService.repository
        override val panelHost: PanelWindowHost<*, *> get() = this@OverlayService.panelWindowHost
        override val panelAttached: Boolean
            get() = initialized && foregroundReady && panelRegistered && Settings.canDrawOverlays(this@OverlayService)
        override val panelViewForInsets: View? get() = if (panelWindowBinding.hasView) panelComposeView else null
        override val panelVisibleNow: Boolean get() = panelWindowBinding.hasView && panelComposeView.visibility == View.VISIBLE
        override val openProgress: Float get() = openProgressState.floatValue
        override val destroying: Boolean get() = windowCoordination.destroying
        override val authorizationPending: Boolean get() = windowCoordination.authorizationPending
        override val panelClosing: Boolean get() = windowCoordination.panelClosing
        override var activeSide: TriggerSide
            get() = activeSideState.value
            set(value) { setActivePanelAnchor(PanelAnchor.fromTriggerSide(value)) }
        override var activeAnchor: PanelAnchor
            get() = activeAnchorState.value
            set(value) { setActivePanelAnchor(value) }
        override val accessibilityMouse: AccessibilityMouseController? get() = this@OverlayService.accessibilityMouse
        override fun getScreenSize(): Pair<Int, Int> = this@OverlayService.getScreenSize()
        override fun setOpenProgress(progress: Float) = panelMotionController.setDragProgress(progress)
        override fun setActiveSession(session: ActivePanelSession) = this@OverlayService.setActivePanelSession(session)
        override fun preparePanelForDragging() = this@OverlayService.preparePanelForDragging(forEdgeDrag = true)
        override fun onEdgeDragFinished() {
            if (!triggerCoordinator.hasActiveEdgeDrag()) {
                windowCoordination.endEdgeDrag()
            }
            val flushedSync = overlayLayerSyncCoordinator.onEdgeDragFinished()
            if (!flushedSync && initialized && !windowCoordination.destroying) {
                updateTriggerViewsVisibility()
            }
        }
        override fun animateOpenPanelSession(session: ActivePanelSession, initialVelocity: Float) =
            this@OverlayService.animateOpenPanelSession(session, initialVelocity)
        override fun animateClosePanel(initialVelocity: Float) = this@OverlayService.animateClosePanel(initialVelocity)
        override fun performTickHaptic(useSystemVibrate: Boolean) = systemController.performTickHaptic(useSystemVibrate)
        override fun executeGestureAction(
            action: GestureAction,
            defaultPanelSide: TriggerSide,
            onOpenPanelAnchor: ((PanelAnchor) -> Unit)?,
            onOpenPanelSide: (TriggerSide) -> Unit
        ): Boolean = systemController.executeGestureAction(action, defaultPanelSide, onOpenPanelAnchor, onOpenPanelSide)
        override fun launchIdleFade(block: suspend CoroutineScope.() -> Unit): Job = serviceScope.launch(block = block)
        override fun resolveAccessibilityTarget(): AccessibilityWindowTarget? =
            if (repository.state.value.advancedConfig.highestOverlayLevel) {
                resolveAccessibilityWindowTarget(applicationInfo.theme)
            } else null
        override fun isPausedNow(): Boolean = triggerPauseClock.evaluate(
            repository.state.value.triggerConfig.tempDisabledUntilMs,
            System.currentTimeMillis(),
            android.os.SystemClock.elapsedRealtime()
        ).paused
        override fun logFailure(message: String, failure: Throwable) {
            logOverlayFailure("TRIGGER_WINDOW_FAIL", message, failure)
        }
    }

    // --- 前台服务常驻通知 ---

    private fun createNotificationChannel() = createOverlayForegroundChannel(this, CHANNEL_ID)

    private fun buildNotification(): Notification =
        buildOverlayForegroundNotification(this, OverlayService::class.java, CHANNEL_ID, ACTION_TOGGLE_PANEL)

    companion object {
        private const val TAG = "OverlayService"
        private const val NOTIFICATION_ID = 1001
        private const val CHANNEL_ID = "global_minus_one_overlay"

        const val ACTION_START = "com.example.globalminusone.action.START"
        const val ACTION_STOP = "com.example.globalminusone.action.STOP"
        const val ACTION_OPEN_PANEL = "com.example.globalminusone.action.OPEN_PANEL"
        const val ACTION_CLOSE_PANEL = "com.example.globalminusone.action.CLOSE_PANEL"
        const val ACTION_TOGGLE_PANEL = "com.example.globalminusone.action.TOGGLE_PANEL"
        const val ACTION_ENTER_EDIT_MODE = "com.example.globalminusone.action.ENTER_EDIT_MODE"
        const val ACTION_OPEN_TRIGGER_ZONE_OVERLAY = "com.example.globalminusone.action.OPEN_TRIGGER_ZONE_OVERLAY"
        const val ACTION_REGION_SCREENSHOT = "com.example.globalminusone.action.REGION_SCREENSHOT"
        const val ACTION_SCREEN_ASSISTANT = "com.example.globalminusone.action.SCREEN_ASSISTANT"
        const val ACTION_BREENO_TOUCH = "com.example.globalminusone.action.BREENO_TOUCH"
        internal const val EXTRA_PENDING_POD_TOKEN = "com.example.globalminusone.extra.PENDING_POD_TOKEN"
        internal const val EXTRA_TRIGGER_SPOT_ID = "com.example.globalminusone.extra.TRIGGER_SPOT_ID"

        private val WARM_FAST_ACTIONS = setOf(
            ACTION_OPEN_PANEL,
            ACTION_CLOSE_PANEL,
            ACTION_TOGGLE_PANEL,
            ACTION_OPEN_TRIGGER_ZONE_OVERLAY,
            ACTION_REGION_SCREENSHOT,
            ACTION_SCREEN_ASSISTANT,
            ACTION_BREENO_TOUCH
        )

        fun start(context: Context, action: String = ACTION_START, silentOnReject: Boolean = false): Boolean =
            dispatch(context, action, silentOnReject).accepted

        internal fun openTriggerZoneOverlay(context: Context, spotId: String? = null): Boolean =
            dispatch(context, ACTION_OPEN_TRIGGER_ZONE_OVERLAY, triggerSpotId = spotId).accepted

        internal fun dispatch(
            context: Context,
            action: String = ACTION_START,
            silentOnReject: Boolean = false,
            pendingPodToken: Long = 0L,
            triggerSpotId: String? = null
        ): OverlayStartReceipt {
            if (action == ACTION_STOP) { stop(context); return OverlayStartReceipt.REQUEST_ACCEPTED }
            val repo = MinusOneRepository.getInstance(context)
            val cleanSpotId = triggerSpotId?.takeIf { it.isNotBlank() }
            val extraConfigurer: ((Intent) -> Unit)? = if (pendingPodToken > 0L || cleanSpotId != null) {
                { intent ->
                    if (pendingPodToken > 0L) intent.putExtra(EXTRA_PENDING_POD_TOKEN, pendingPodToken)
                    if (cleanSpotId != null) intent.putExtra(EXTRA_TRIGGER_SPOT_ID, cleanSpotId)
                }
            } else {
                null
            }
            return dispatchOverlayForegroundCommand(
                context = context,
                serviceClass = OverlayService::class.java,
                action = action,
                serviceEnabled = repo.state.value.triggerConfig.serviceEnabled,
                isServiceRunning = repo.isOverlayServiceRunning.value,
                isPanelExpanded = repo.isPanelExpanded.value,
                silentOnReject = silentOnReject,
                isCaptureAction = action == ACTION_SCREEN_ASSISTANT || action == ACTION_REGION_SCREENSHOT,
                openPanelAction = ACTION_OPEN_PANEL,
                extraConfigurer = extraConfigurer
            ) { failure, silent ->
                reportOverlayStartRejected(context, TAG, failure, silent) {
                    MinusOneRepository.getInstance(context.applicationContext).setOverlayServiceRunning(false)
                }
            }
        }

        fun stop(context: Context) {
            // Keep stop ordered with pending starts. A raw stopService can cancel a
            // startForegroundService request before its foreground acknowledgement.
            val intent = Intent(context, OverlayService::class.java).setAction(ACTION_STOP)
            val clearRunning = { MinusOneRepository.getInstance(context.applicationContext).setOverlayServiceRunning(false) }
            try {
                ContextCompat.startForegroundService(context, intent)
            } catch (failure: SecurityException) {
                stopOverlayAfterRequestRejected(context, TAG, OverlayService::class.java, failure, clearRunning)
            } catch (failure: IllegalStateException) {
                stopOverlayAfterRequestRejected(context, TAG, OverlayService::class.java, failure, clearRunning)
            }
        }
    }
}

internal fun clearPendingPanelPodForToken(
    pendingPodToken: Long,
    clearByToken: (Long) -> Unit = { token ->
        com.example.globalminusone.system.ai.ScreenCaptureAiBridge.clearPendingPanelPod(token)
    }
): Boolean {
    if (pendingPodToken <= 0L) return false
    clearByToken(pendingPodToken)
    return true
}
