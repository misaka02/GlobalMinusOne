package com.example.globalminusone.service

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.widget.Toast
import com.example.globalminusone.data.ActivityStatisticsStore
import com.example.globalminusone.data.AdvancedConfig
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.ScenarioModeItem
import com.example.globalminusone.data.state.advancedConfigFlow
import com.example.globalminusone.service.capture.runBoundedBlockingWork
import com.example.globalminusone.system.ScenarioSignalProbe
import com.example.globalminusone.system.SystemAccessibilityActions
import com.example.globalminusone.system.copyTextSafely
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import com.example.globalminusone.service.overlay.AccessibilityServiceCapabilityPolicy
import com.example.globalminusone.service.overlay.ActiveWindowTracker
import com.example.globalminusone.service.overlay.NotificationEventGate
import com.example.globalminusone.service.overlay.ScenarioAdjustmentTracker
import com.example.globalminusone.service.overlay.ScenarioConditionMonitor
import com.example.globalminusone.service.overlay.SharedPreferencesScenarioRestorePersistence
import com.example.globalminusone.service.overlay.tryRestoreOverlayOnUnlock
import com.example.globalminusone.service.overlay.SilentScreenshotRetryCoordinator
import com.example.globalminusone.service.overlay.captureAccessibilityScreenSnapshot
import com.example.globalminusone.service.overlay.executeSilentScreenshotPass
import com.example.globalminusone.service.overlay.extractNotificationDedupFingerprint
import com.example.globalminusone.service.overlay.extractNotificationVerificationCodeFromFields
import com.example.globalminusone.service.overlay.isEligiblePendingAutoJump
import com.example.globalminusone.service.overlay.isNonActivityWindowClass
import com.example.globalminusone.service.overlay.isTrackableForegroundPackage
import com.example.globalminusone.service.overlay.isVerifiedActivityClass

/**
 * 全局负一屏增强辅助服务：
 * 1. 实时感知当前前台运行的应用包名，用于全屏游戏/黑名单应用的边缘手势自动避让与情景模式；
 * 2. 监听通知栏自动提取验证码并复制到剪贴板；
 * 3. 提供全局快捷动作（返回键、桌面、多任务、切换上个应用、锁屏、截屏、通知栏、快捷设置、电源菜单、分屏等）。
 */
typealias ActiveWindowInfo = com.example.globalminusone.service.overlay.ActiveWindowInfo

class GlobalAccessibilityService : AccessibilityService(), SystemAccessibilityActions {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val notificationGate = NotificationEventGate()
    private val autoJumpNotificationGate = NotificationEventGate()
    private val statisticsNotificationGate = NotificationEventGate()
    private val verificationGate = NotificationEventGate()
    private val activeWindowTracker = ActiveWindowTracker()
    private val activityVerifyCache = HashMap<String, Boolean>(32)
    private val screenshotExecutor = java.util.concurrent.Executors.newSingleThreadExecutor()
    private val screenshotRetryCoordinator =
        SilentScreenshotRetryCoordinator(mainHandler::postDelayed, mainHandler::removeCallbacks)
    private val lastAppScheduler =
        LastAppDoubleRecentsScheduler(mainHandler::postDelayed, mainHandler::removeCallbacks)
    private var cachedKeyguardManager: android.app.KeyguardManager? = null
    private var cachedPowerManager: android.os.PowerManager? = null
    private var serviceScope: CoroutineScope? = null
    private lateinit var scenarioTracker: ScenarioAdjustmentTracker
    private var scenarioConditionMonitor: ScenarioConditionMonitor? = null
    private var pendingStartupScenarioRecovery = false
    private val foregroundGeneration = AtomicLong(0L)
    private var lastObservedScenarioModes: List<ScenarioModeItem>? = null
    private var screenReceiverRegistered = false
    private val screenReceiver = object : android.content.BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_SCREEN_OFF -> restoreScenario()
                Intent.ACTION_USER_PRESENT -> {
                    ActivityStatisticsStore.get(this@GlobalAccessibilityService).recordUnlock()
                    tryRecoverPendingStartupScenario(); reevaluateActiveScenario(); restoreOverlayOnUnlockIfNeeded()
                }
            }
        }
    }
    private fun restoreOverlayOnUnlockIfNeeded() {
        val repo = MinusOneRepository.getInstance(this)
        val cfg = repo.state.value.triggerConfig
        tryRestoreOverlayOnUnlock(
            this, cfg.serviceEnabled, cfg.autoStartOnBoot,
            repo.isOverlayServiceRunning.value, repo.isStartupConfigDegraded
        ) { OverlayService.start(this, silentOnReject = true) }
    }

    private fun unregisterScreenReceiver() {
        if (screenReceiverRegistered) runCatching { unregisterReceiver(screenReceiver) }
        screenReceiverRegistered = false
    }

    override fun activeWindowRoot(): android.view.accessibility.AccessibilityNodeInfo? = rootInActiveWindow

    private fun readActiveRootPackageName(): String? {
        val root = runCatching { rootInActiveWindow }.getOrNull()
        return readNodePackageNameAndRecycle(root, Build.VERSION.SDK_INT)
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        cachedKeyguardManager = getSystemService(Context.KEYGUARD_SERVICE) as? android.app.KeyguardManager
        cachedPowerManager = getSystemService(Context.POWER_SERVICE) as? android.os.PowerManager
        instance = this
        _connectedState.value = true
        com.example.globalminusone.system.accessibility.AccessibilityKeepAliveStore.enqueueResetPulseFailures(this)
        scenarioTracker = ScenarioAdjustmentTracker(SharedPreferencesScenarioRestorePersistence(this))
        pendingStartupScenarioRecovery = scenarioTracker.hasPendingPersistedRestore()
        tryRecoverPendingStartupScenario()
        val repo = MinusOneRepository.getInstance(this)
        applyServiceCapabilities(repo.state.value.advancedConfig, inspectingScreenNow = false)
        lastObservedScenarioModes = repo.state.value.advancedConfig.scenarioModes
        val initialPkg = readActiveRootPackageName()
        if (isTrackableForegroundPackage(packageName, initialPkg) && initialPkg != null) {
            val snap = activeWindowTracker.record(
                initialPkg, "", isVerifiedActivity = false, System.currentTimeMillis(), trustRootFallback = true
            )
            foregroundGeneration.incrementAndGet()
            _activeWindow.value = snap.current
            _recentActivities.value = snap.history
            repo.updateForegroundPackage(initialPkg)
            applyScenarioForPackageSafely(initialPkg, repo, "onServiceConnected")
        }
        serviceScope?.cancel()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        serviceScope = scope
        scenarioConditionMonitor = ScenarioConditionMonitor(this, scope) {
            reevaluateActiveScenario()
        }.apply { syncScenarioModes(repo.state.value.advancedConfig.scenarioModes) }
        scope.launch {
            repo.advancedConfigFlow().collect { adv ->
                applyServiceCapabilities(adv, inspectingScreenNow = false)
                scenarioConditionMonitor?.syncScenarioModes(adv.scenarioModes)
                val prevModes = lastObservedScenarioModes
                lastObservedScenarioModes = adv.scenarioModes
                if (prevModes != null && prevModes != adv.scenarioModes) reevaluateActiveScenario()
            }
        }
        if (!screenReceiverRegistered) {
            androidx.core.content.ContextCompat.registerReceiver(this, screenReceiver,
                android.content.IntentFilter().apply {
                    addAction(Intent.ACTION_SCREEN_OFF)
                    addAction(Intent.ACTION_USER_PRESENT)
                }, androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED)
            screenReceiverRegistered = true
        }
        Log.d(TAG, "GlobalAccessibilityService connected")
    }

    private fun applyServiceCapabilities(config: AdvancedConfig, inspectingScreenNow: Boolean) {
        AccessibilityServiceCapabilityPolicy.applyTo(this, config, inspectingScreenNow, TAG)
    }

    private fun isDeviceUnlockedAndInteractive(): Boolean =
        cachedPowerManager?.isInteractive != false && cachedKeyguardManager?.isKeyguardLocked != true

    private fun tryRecoverPendingStartupScenario() {
        if (!::scenarioTracker.isInitialized || !pendingStartupScenarioRecovery) return
        if (!isDeviceUnlockedAndInteractive()) return
        val recovered = scenarioTracker.recoverPendingOnStartup(
            readVolume = { ScenarioSignalProbe.getMediaVolumePercent(this) },
            writeVolume = { ScenarioSignalProbe.setMediaVolumePercent(this, it) },
            readBrightness = { ScenarioSignalProbe.getBrightnessPercent(this) },
            writeBrightness = { ScenarioSignalProbe.setBrightnessPercent(this, it) }
        )
        pendingStartupScenarioRecovery = !recovered
    }

    private fun resetServiceSession() {
        lastAppScheduler.cancel()
        screenshotRetryCoordinator.cancelAll()
        scenarioConditionMonitor?.destroy(); scenarioConditionMonitor = null
        pendingStartupScenarioRecovery = false
        restoreScenario()
        lastObservedScenarioModes = null
        unregisterScreenReceiver()
        serviceScope?.cancel(); serviceScope = null
        cachedKeyguardManager = null; cachedPowerManager = null
        notificationGate.clear(); autoJumpNotificationGate.clear()
        statisticsNotificationGate.clear(); verificationGate.clear()
        activityVerifyCache.clear()
        val cleared = activeWindowTracker.clear()
        foregroundGeneration.incrementAndGet()
        instance = null
        _connectedState.value = false
        _activeWindow.value = cleared.current
        _recentActivities.value = cleared.history
        MinusOneRepository.getInstance(this).updateForegroundPackage("")
    }

    override fun onUnbind(intent: Intent?): Boolean {
        resetServiceSession()
        Log.d(TAG, "GlobalAccessibilityService unbound")
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        resetServiceSession()
        screenshotExecutor.shutdown()
        Log.d(TAG, "GlobalAccessibilityService destroyed")
        super.onDestroy()
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        reevaluateActiveScenario()
    }

    override fun onInterrupt() {
        com.example.globalminusone.data.diagnostics.AppRuntimeLogStore.warn(
            com.example.globalminusone.data.diagnostics.RuntimeLogCategory.OVERLAY,
            "A11Y_INTERRUPTED",
            "GlobalAccessibilityService interrupted"
        )
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        val repo = MinusOneRepository.getInstance(this)

        when (event.eventType) {
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED -> {
                val pkg = event.packageName?.toString() ?: return
                if (::scenarioTracker.isInitialized && scenarioTracker.activePackage != null) {
                    val locked = cachedKeyguardManager?.isKeyguardLocked == true
                    val interactive = cachedPowerManager?.isInteractive != false
                    if (locked || !interactive) restoreScenario()
                }
                // 过滤自身、SystemUI 及常见输入法窗口
                if (isTrackableForegroundPackage(packageName, pkg)) {
                    com.example.globalminusone.core.async.runCatchingCancellable {
                        val rawClass = event.className?.toString().orEmpty()
                        val verified = isVerifiedActivityClass(packageManager, pkg, rawClass, activityVerifyCache)
                        val rootFallback = !verified && !isNonActivityWindowClass(rawClass) &&
                            readActiveRootPackageName() == pkg
                        val snap = activeWindowTracker.record(
                            pkg, rawClass, verified, System.currentTimeMillis(), trustRootFallback = rootFallback
                        )
                        _activeWindow.value = snap.current
                        _recentActivities.value = snap.history
                        if (snap.foregroundAdopted && snap.current.packageName.isNotBlank()) {
                            foregroundGeneration.incrementAndGet()
                            repo.updateForegroundPackage(snap.current.packageName)
                            applyScenarioForPackageSafely(snap.current.packageName, repo, "onAccessibilityEvent")
                        }
                    }.onFailure { e ->
                        com.example.globalminusone.data.diagnostics.AppRuntimeLogStore.error(
                            com.example.globalminusone.data.diagnostics.RuntimeLogCategory.OVERLAY,
                            "A11Y_WINDOW_EVENT_FAIL",
                            "pkg=$pkg ${e.javaClass.simpleName}: ${e.message.orEmpty().take(120)}"
                        )
                    }
                }
            }
            AccessibilityEvent.TYPE_NOTIFICATION_STATE_CHANGED -> {
                com.example.globalminusone.core.async.runCatchingCancellable {
                    recordNotificationStatistics(event, repo)
                    handleNotificationPreferences(event, repo)
                    if (repo.state.value.advancedConfig.autoCopyVerificationCode) {
                        handleNotificationVerificationCode(event, repo)
                    }
                }.onFailure { e ->
                    com.example.globalminusone.data.diagnostics.AppRuntimeLogStore.error(
                        com.example.globalminusone.data.diagnostics.RuntimeLogCategory.OVERLAY,
                        "A11Y_NOTIFICATION_FAIL",
                        "${e.javaClass.simpleName}: ${e.message.orEmpty().take(120)}"
                    )
                }
            }
        }
    }

    private fun applyScenarioForPackageSafely(pkg: String, repo: MinusOneRepository, source: String) {
        executeScenarioApplySafely(pkg, source) { applyScenarioForPackage(pkg, repo) }
    }

    private fun applyScenarioForPackage(pkg: String, repo: MinusOneRepository) {
        if (cachedPowerManager?.isInteractive != true || cachedKeyguardManager?.isKeyguardLocked == true) return
        tryRecoverPendingStartupScenario()
        val modes = repo.state.value.advancedConfig.scenarioModes
        if (modes.none { it.enabled }) {
            if (::scenarioTracker.isInitialized && scenarioTracker.activePackage != null) restoreScenario()
            return
        }
        val signals = ScenarioSignalProbe.readSignals(this, pkg, rules = modes)
        val scenario = com.example.globalminusone.data.policy.resolveMatchingScenarioRule(modes, signals)
        if (::scenarioTracker.isInitialized && scenario != null) {
            scenarioTracker.apply(
                pkg = pkg,
                volumeTarget = scenario.volumePercent,
                brightnessTarget = scenario.brightnessPercent,
                readVolume = { ScenarioSignalProbe.getMediaVolumePercent(this) },
                writeVolume = { ScenarioSignalProbe.setMediaVolumePercent(this, it) },
                readBrightness = { ScenarioSignalProbe.getBrightnessPercent(this) },
                writeBrightness = { ScenarioSignalProbe.setBrightnessPercent(this, it) }
            )
            com.example.globalminusone.data.diagnostics.AppRuntimeLogStore.info(
                com.example.globalminusone.data.diagnostics.RuntimeLogCategory.SCENARIO,
                "SCENARIO_MATCH",
                "触发情景「${scenario.appLabel.ifBlank { pkg }}」",
                refId = pkg
            )
        } else if (::scenarioTracker.isInitialized && scenarioTracker.activePackage != null) {
            restoreScenario()
        }
    }

    private fun recordNotificationStatistics(event: AccessibilityEvent, repo: MinusOneRepository) {
        val pkg = event.packageName?.toString() ?: return
        val allowed = repo.state.value.advancedConfig.notificationPreferences.allowedPackages
        if (pkg == packageName || pkg !in allowed) return
        val notification = event.parcelableData as? android.app.Notification ?: return
        if (notification.flags and (android.app.Notification.FLAG_ONGOING_EVENT or
                    android.app.Notification.FLAG_FOREGROUND_SERVICE) != 0) return
        val fingerprint = extractNotificationDedupFingerprint(pkg, notification, requireContent = true) ?: return
        if (statisticsNotificationGate.accept(fingerprint, android.os.SystemClock.elapsedRealtime())) {
            ActivityStatisticsStore.get(this).recordNotification()
        }
    }

    private fun handleNotificationPreferences(event: AccessibilityEvent, repo: MinusOneRepository) {
        val prefs = repo.state.value.advancedConfig.notificationPreferences
        if (!prefs.reminderEnabled && !prefs.autoJumpEnabled) return
        val pkg = event.packageName?.toString() ?: return
        if (pkg == packageName || pkg !in prefs.allowedPackages) return
        val notification = event.parcelableData as? android.app.Notification ?: return
        if (notification.flags and android.app.Notification.FLAG_ONGOING_EVENT != 0) return
        val key = extractNotificationDedupFingerprint(pkg, notification) ?: return
        val now = android.os.SystemClock.elapsedRealtime()
        if (prefs.reminderEnabled && notificationGate.accept(key, now)) {
            val label = runCatching { packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString() }.getOrDefault(pkg)
            Toast.makeText(this, "$label 有新通知", Toast.LENGTH_SHORT).show()
            if (prefs.vibrate) runCatching {
                (getSystemService(Context.VIBRATOR_SERVICE) as? android.os.Vibrator)?.vibrate(android.os.VibrationEffect.createOneShot(80, android.os.VibrationEffect.DEFAULT_AMPLITUDE))
            }
        }
        val pending = notification.contentIntent
        val eligibleJump = prefs.autoJumpEnabled && isEligiblePendingAutoJump(
            pending = pending, pkg = pkg,
            interactive = cachedPowerManager?.isInteractive == true,
            locked = cachedKeyguardManager?.isKeyguardLocked != false,
            editMode = repo.state.value.editMode,
            panelExpanded = repo.isPanelExpanded.value
        )
        if (eligibleJump && pending != null && autoJumpNotificationGate.accept(key, now)) {
            runCatching {
                val options = if (Build.VERSION.SDK_INT >= 34) {
                    @Suppress("DEPRECATION")
                    val mode = if (Build.VERSION.SDK_INT >= 35) android.app.ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOW_ALWAYS
                        else android.app.ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED
                    android.app.ActivityOptions.makeBasic().setPendingIntentBackgroundActivityStartMode(mode).toBundle()
                } else null
                pending.send(this, 0, null, null, null, null, options)
            }.onFailure { Toast.makeText(this, "通知跳转已失效或被系统阻止", Toast.LENGTH_SHORT).show() }
        }
    }

    private fun handleNotificationVerificationCode(event: AccessibilityEvent, repo: MinusOneRepository) {
        val pkg = event.packageName?.toString() ?: return
        if (pkg == packageName || pkg !in repo.state.value.advancedConfig.notificationPreferences.allowedPackages) return
        val notification = event.parcelableData as? android.app.Notification ?: return
        if (notification.flags and android.app.Notification.FLAG_ONGOING_EVENT != 0) return
        val texts = mutableListOf<CharSequence>()
        event.text?.forEach { texts.add(it) }
        val parcelable = event.parcelableData
        if (parcelable is android.app.Notification) {
            parcelable.tickerText?.let { texts.add(it) }
            parcelable.extras?.let { extras ->
                extras.getCharSequence(android.app.Notification.EXTRA_TITLE)?.let { texts.add(it) }
                extras.getCharSequence(android.app.Notification.EXTRA_TEXT)?.let { texts.add(it) }
                extras.getCharSequence(android.app.Notification.EXTRA_BIG_TEXT)?.let { texts.add(it) }
            }
        }
        val code = extractNotificationVerificationCodeFromFields(texts) ?: return
        if (!verificationGate.accept(listOf(pkg, code).hashCode(), android.os.SystemClock.elapsedRealtime())) return
        // OTPs must not enter persistent clipboard history or appear in a Toast preview.
        if (copyTextSafely(applicationContext, "VerificationCode", code, sensitive = true)) {
            Toast.makeText(applicationContext, "已自动复制验证码", Toast.LENGTH_SHORT).show()
        }
    }

    fun reevaluateActiveScenario() {
        val expectedGen = foregroundGeneration.get()
        mainHandler.post {
            if (instance !== this || foregroundGeneration.get() != expectedGen) return@post
            val repo = MinusOneRepository.getInstance(this)
            val livePkg = activeWindowTracker.currentTrustedPackage().ifBlank { repo.currentForegroundPackage.value }
            if (livePkg.isNotBlank()) applyScenarioForPackageSafely(livePkg, repo, "reevaluateActiveScenario")
        }
    }

    private fun restoreScenario() {
        if (!::scenarioTracker.isInitialized) return
        scenarioTracker.restoreAll(
            writeVolume = { ScenarioSignalProbe.setMediaVolumePercent(this, it) },
            writeBrightness = { ScenarioSignalProbe.setBrightnessPercent(this, it) },
            readVolume = { ScenarioSignalProbe.getMediaVolumePercent(this) },
            readBrightness = { ScenarioSignalProbe.getBrightnessPercent(this) }
        )
    }

    // --- 便捷系统级全局动作 ---

    private fun captureDisplaySize(): Pair<Int, Int> {
        val wm = getSystemService(android.view.WindowManager::class.java)
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && wm != null) {
            val bounds = wm.currentWindowMetrics.bounds
            bounds.width().coerceAtLeast(1) to bounds.height().coerceAtLeast(1)
        } else {
            val realDm = android.util.DisplayMetrics()
            @Suppress("DEPRECATION")
            wm?.defaultDisplay?.getRealMetrics(realDm)
            val fallbackDm = resources.displayMetrics
            val w = realDm.widthPixels.takeIf { it > 0 } ?: fallbackDm.widthPixels
            val h = realDm.heightPixels.takeIf { it > 0 } ?: fallbackDm.heightPixels
            w.coerceAtLeast(1) to h.coerceAtLeast(1)
        }
    }

    fun dispatchSwipeGesture(
        startX: Float,
        startY: Float,
        endX: Float,
        endY: Float,
        durationMs: Long = 280L,
        onResult: (Boolean) -> Unit
    ) {
        val (screenW, screenH) = captureDisplaySize()
        val maxW = screenW.coerceAtLeast(100).toFloat()
        val maxH = screenH.coerceAtLeast(100).toFloat()
        val hiX = (maxW - 2f).coerceAtLeast(2f)
        val hiY = (maxH - 2f).coerceAtLeast(2f)
        val sx = startX.coerceIn(2f, hiX)
        val sy = startY.coerceIn(2f, hiY)
        val ex = endX.coerceIn(2f, hiX)
        val ey = endY.coerceIn(2f, hiY)
        val dur = durationMs.coerceIn(140L, 650L)

        val done = java.util.concurrent.atomic.AtomicBoolean(false)
        var timeoutRunnable: Runnable? = null
        fun finish(ok: Boolean) {
            if (done.compareAndSet(false, true)) {
                timeoutRunnable?.let(mainHandler::removeCallbacks)
                timeoutRunnable = null
                mainHandler.post { onResult(ok) }
            }
        }

        val path = android.graphics.Path().apply {
            moveTo(sx, sy)
            lineTo(ex, ey)
        }
        val gesture = android.accessibilityservice.GestureDescription.Builder()
            .addStroke(android.accessibilityservice.GestureDescription.StrokeDescription(path, 0L, dur))
            .build()
        timeoutRunnable = Runnable { finish(false) }.also { mainHandler.postDelayed(it, dur + 900L) }
        val accepted = runCatching {
            dispatchGesture(gesture, object : AccessibilityService.GestureResultCallback() {
                override fun onCompleted(gd: android.accessibilityservice.GestureDescription?) = finish(true)
                override fun onCancelled(gd: android.accessibilityservice.GestureDescription?) = finish(false)
            }, mainHandler)
        }.getOrDefault(false)
        if (!accepted) finish(false)
    }

    override fun performBack(): Boolean = performGlobalAction(GLOBAL_ACTION_BACK)

    override fun performHome(): Boolean = performGlobalAction(GLOBAL_ACTION_HOME)

    override fun performRecents(): Boolean = performGlobalAction(GLOBAL_ACTION_RECENTS)

    override fun performLockScreen(): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN)

    override fun performScreenshot(): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && performGlobalAction(GLOBAL_ACTION_TAKE_SCREENSHOT)

    /** Captures display buffer as software ARGB_8888 Bitmap on API 30+ without system screenshot UI. */
    fun captureSilentScreenBitmap(
        retryOnRateLimit: Boolean = true,
        onResult: (android.graphics.Bitmap?, Int) -> Unit
    ): () -> Unit {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) { onResult(null, -1); return {} }
        val token = screenshotRetryCoordinator.beginRequest()
        executeSilentScreenshotPass(
            this, screenshotExecutor, mainHandler, screenshotRetryCoordinator, token,
            retryOnRateLimit, TAG, { instance === this }, onResult
        )
        return token::cancel
    }

    override fun performNotifications(): Boolean = performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS)
    override fun performQuickSettings(): Boolean = performGlobalAction(GLOBAL_ACTION_QUICK_SETTINGS)
    override fun performPowerDialog(): Boolean = performGlobalAction(GLOBAL_ACTION_POWER_DIALOG)

    fun dismissNotificationShade(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
        performGlobalAction(GLOBAL_ACTION_DISMISS_NOTIFICATION_SHADE)

    override fun performLastApp(): Boolean = lastAppScheduler.trigger(
        isStillActive = { instance === this && _connectedState.value },
        performRecents = ::performRecents
    )

    /** Captures a sanitized snapshot of visible text, media bounds, and third-party floating overlay obstructions. */
    suspend fun captureAccessibilitySnapshot(
        timeoutMs: Long = 520L
    ): com.example.globalminusone.screenassistant.AccessibilityScreenSnapshot {
        val deadlineMs = android.os.SystemClock.elapsedRealtime() + timeoutMs
        return captureAccessibilityScreenSnapshot(
            service = this,
            screenSize = captureDisplaySize(),
            tag = TAG,
            justEnabledInspection = false
        ) { pass ->
            val remainingMs = deadlineMs - android.os.SystemClock.elapsedRealtime()
            if (remainingMs <= 0L) null else runBoundedBlockingWork(timeoutMs = remainingMs, block = pass)
        }
    }

    companion object {
        private const val TAG = "GlobalAccessibility"

        @Volatile
        var instance: GlobalAccessibilityService? = null

        private val _connectedState = MutableStateFlow(false)
        val connectedState: StateFlow<Boolean> = _connectedState.asStateFlow()

        private val _activeWindow = MutableStateFlow(ActiveWindowInfo())
        val activeWindow: StateFlow<ActiveWindowInfo> = _activeWindow.asStateFlow()

        private val _recentActivities = MutableStateFlow<List<ActiveWindowInfo>>(emptyList())
        val recentActivities: StateFlow<List<ActiveWindowInfo>> = _recentActivities.asStateFlow()

        /**
         * BUG-004 fix: Checks whether the accessibility service is enabled in system settings
         * so the UI can distinguish between "not enabled" vs "enabled in settings but disconnected/killed by OEM".
         */
        fun isEnabledInSystemSettings(context: Context): Boolean = runCatching {
            val enabledServices = Settings.Secure.getString(
                context.contentResolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            ) ?: return false
            val expectedFull = "${context.packageName}/${GlobalAccessibilityService::class.java.name}"
            val expectedShort = "${context.packageName}/.service.${GlobalAccessibilityService::class.java.simpleName}"
            enabledServices.split(':').any { entry ->
                entry.equals(expectedFull, ignoreCase = true) || entry.equals(expectedShort, ignoreCase = true)
            }
        }.getOrDefault(false)
    }
}

internal class LastAppDoubleRecentsScheduler(
    private val postDelayed: (Runnable, Long) -> Unit,
    private val removeCallbacks: (Runnable) -> Unit,
    private val delayMs: Long = 120L
) {
    private var pending: Runnable? = null

    fun trigger(isStillActive: () -> Boolean, performRecents: () -> Boolean): Boolean {
        val success = performRecents()
        if (success) {
            cancel()
            val task = object : Runnable {
                override fun run() {
                    if (pending !== this) return
                    pending = null
                    if (isStillActive()) performRecents()
                }
            }
            pending = task
            postDelayed(task, delayMs)
        }
        return success
    }

    fun cancel() {
        pending?.let(removeCallbacks)
        pending = null
    }
}

internal fun executeScenarioApplySafely(pkg: String, source: String, block: () -> Unit): Boolean =
    com.example.globalminusone.core.async.runCatchingCancellable(block)
        .onFailure { e ->
            com.example.globalminusone.data.diagnostics.AppRuntimeLogStore.error(
                com.example.globalminusone.data.diagnostics.RuntimeLogCategory.SCENARIO,
                "A11Y_SCENARIO_APPLY_FAIL",
                "$source pkg=$pkg ${e.javaClass.simpleName}: ${e.message.orEmpty().take(120)}"
            )
        }
        .isSuccess

@Suppress("DEPRECATION")
internal fun readNodePackageNameAndRecycle(
    node: android.view.accessibility.AccessibilityNodeInfo?,
    sdkInt: Int
): String? {
    if (node == null) return null
    return readNodePackageNameAndRecycle(
        readPackage = { node.packageName?.toString() },
        recycle = { runCatching { node.recycle() } },
        sdkInt = sdkInt
    )
}

internal fun readNodePackageNameAndRecycle(
    readPackage: () -> String?,
    recycle: () -> Unit,
    sdkInt: Int
): String? = try {
    readPackage()
} finally {
    if (sdkInt < Build.VERSION_CODES.TIRAMISU) {
        recycle()
    }
}
