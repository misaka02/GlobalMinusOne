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
import com.example.globalminusone.data.state.advancedConfigFlow
import com.example.globalminusone.service.capture.runBoundedBlockingWork
import com.example.globalminusone.system.SystemAccessibilityActions
import com.example.globalminusone.system.SystemController
import com.example.globalminusone.system.copyTextSafely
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
import com.example.globalminusone.service.overlay.captureAccessibilityScreenSnapshot
import com.example.globalminusone.service.overlay.extractNotificationVerificationCode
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
    private val statisticsNotificationGate = NotificationEventGate()
    private val verificationGate = NotificationEventGate()
    private val activeWindowTracker = ActiveWindowTracker()
    private val activityVerifyCache = HashMap<String, Boolean>(32)
    private val screenshotExecutor = java.util.concurrent.Executors.newSingleThreadExecutor()
    private var systemController: SystemController? = null
    private var cachedKeyguardManager: android.app.KeyguardManager? = null
    private var cachedPowerManager: android.os.PowerManager? = null
    private var serviceScope: CoroutineScope? = null
    private val inspectionDepth = java.util.concurrent.atomic.AtomicInteger(0)
    private val scenarioTracker = ScenarioAdjustmentTracker()
    private var screenReceiverRegistered = false
    private val screenReceiver = object : android.content.BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_SCREEN_OFF -> restoreScenario()
                Intent.ACTION_USER_PRESENT -> ActivityStatisticsStore.get(this@GlobalAccessibilityService).recordUnlock()
            }
        }
    }
    private fun unregisterScreenReceiver() {
        if (screenReceiverRegistered) runCatching { unregisterReceiver(screenReceiver) }
        screenReceiverRegistered = false
    }

    override fun activeWindowRoot(): android.view.accessibility.AccessibilityNodeInfo? = rootInActiveWindow

    override fun onServiceConnected() {
        super.onServiceConnected()
        cachedKeyguardManager = getSystemService(Context.KEYGUARD_SERVICE) as? android.app.KeyguardManager
        cachedPowerManager = getSystemService(Context.POWER_SERVICE) as? android.os.PowerManager
        instance = this
        _connectedState.value = true
        com.example.globalminusone.system.accessibility.AccessibilityKeepAliveStore.resetPulseFailures(this)
        systemController = SystemController(this)
        val repo = MinusOneRepository.getInstance(this)
        applyServiceCapabilities(repo.state.value.advancedConfig, inspectingScreenNow = false)
        val initialPkg = runCatching { rootInActiveWindow?.packageName?.toString() }.getOrNull()
        if (isTrackableForegroundPackage(packageName, initialPkg) && initialPkg != null) {
            val snap = activeWindowTracker.record(initialPkg, "", false, System.currentTimeMillis())
            _activeWindow.value = snap.current
            _recentActivities.value = snap.history
            repo.updateForegroundPackage(initialPkg)
            applyScenarioForPackage(initialPkg, repo)
        }
        serviceScope?.cancel()
        serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate).apply {
            launch {
                repo.advancedConfigFlow().collect { adv ->
                    applyServiceCapabilities(adv, inspectionDepth.get() > 0)
                }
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

    private fun resetServiceSession() {
        restoreScenario()
        unregisterScreenReceiver()
        serviceScope?.cancel()
        serviceScope = null
        cachedKeyguardManager = null
        cachedPowerManager = null
        notificationGate.clear()
        statisticsNotificationGate.clear()
        verificationGate.clear()
        activityVerifyCache.clear()
        val cleared = activeWindowTracker.clear()
        instance = null
        _connectedState.value = false
        _activeWindow.value = cleared.current
        _recentActivities.value = cleared.history
        systemController?.release()
        systemController = null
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

    override fun onInterrupt() {
        Log.w(TAG, "GlobalAccessibilityService interrupted")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        val repo = MinusOneRepository.getInstance(this)

        when (event.eventType) {
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED -> {
                val pkg = event.packageName?.toString() ?: return
                if (scenarioTracker.activePackage != null) {
                    val locked = cachedKeyguardManager?.isKeyguardLocked == true
                    val interactive = cachedPowerManager?.isInteractive != false
                    if (locked || !interactive) restoreScenario()
                }
                // 过滤自身、SystemUI 及常见输入法窗口
                if (isTrackableForegroundPackage(packageName, pkg)) {
                    try {
                        val rawClass = event.className?.toString().orEmpty()
                        val verified = isVerifiedActivityClass(packageManager, pkg, rawClass, activityVerifyCache)
                        val snap = activeWindowTracker.record(pkg, rawClass, verified, System.currentTimeMillis())
                        _activeWindow.value = snap.current
                        _recentActivities.value = snap.history
                        repo.updateForegroundPackage(pkg)

                        // 检查并应用情景模式（含退出应用后自动恢复先前音量与亮度）
                        applyScenarioForPackage(pkg, repo)
                    } catch (e: Throwable) {
                        Log.e(TAG, "Error handling window state changed: $pkg", e)
                    }
                }
            }
            AccessibilityEvent.TYPE_NOTIFICATION_STATE_CHANGED -> {
                try {
                    recordNotificationStatistics(event, repo)
                    handleNotificationPreferences(event, repo)
                    if (repo.state.value.advancedConfig.autoCopyVerificationCode) {
                        handleNotificationVerificationCode(event, repo)
                    }
                } catch (e: Throwable) {
                    Log.e(TAG, "Error handling notification verification code", e)
                }
            }
        }
    }

    private fun applyScenarioForPackage(pkg: String, repo: MinusOneRepository) {
        if (cachedPowerManager?.isInteractive != true || cachedKeyguardManager?.isKeyguardLocked == true) return
        val sc = systemController ?: return
        val signals = com.example.globalminusone.system.ScenarioSignalProbe.readSignals(this, pkg)
        val scenario = com.example.globalminusone.data.policy.resolveMatchingScenarioRule(
            repo.state.value.advancedConfig.scenarioModes,
            signals
        )
        if (scenario != null) {
            scenarioTracker.apply(
                pkg = pkg,
                volumeTarget = scenario.volumePercent,
                brightnessTarget = scenario.brightnessPercent,
                readVolume = sc::getMediaVolumePercent,
                writeVolume = sc::setMediaVolumePercent,
                readBrightness = sc::getBrightnessPercent,
                writeBrightness = sc::setBrightnessPercent
            )
            com.example.globalminusone.data.diagnostics.AppRuntimeLogStore.info(
                com.example.globalminusone.data.diagnostics.RuntimeLogCategory.SCENARIO,
                "SCENARIO_MATCH",
                "触发情景「${scenario.appLabel.ifBlank { pkg }}」",
                refId = pkg
            )
        } else if (scenarioTracker.activePackage != null) {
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
        val title = notification.extras?.getCharSequence(android.app.Notification.EXTRA_TITLE)?.toString().orEmpty()
        val body = notification.extras?.getCharSequence(android.app.Notification.EXTRA_TEXT)?.toString().orEmpty()
        if (title.isBlank() && body.isBlank() && notification.tickerText.isNullOrBlank()) return
        val fingerprint = listOf(pkg, notification.`when`, title, body, notification.contentIntent).hashCode()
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
        val key = listOf(pkg, notification.`when`, notification.contentIntent,
            notification.extras?.getCharSequence(android.app.Notification.EXTRA_TEXT)?.toString()?.hashCode()).hashCode()
        if (!notificationGate.accept(key, android.os.SystemClock.elapsedRealtime())) return
        if (prefs.reminderEnabled) {
            val label = runCatching { packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString() }.getOrDefault(pkg)
            Toast.makeText(this, "$label 有新通知", Toast.LENGTH_SHORT).show()
            if (prefs.vibrate) runCatching {
                (getSystemService(Context.VIBRATOR_SERVICE) as? android.os.Vibrator)?.vibrate(android.os.VibrationEffect.createOneShot(80, android.os.VibrationEffect.DEFAULT_AMPLITUDE))
            }
        }
        val pending = notification.contentIntent
        val interactive = cachedPowerManager?.isInteractive == true
        val locked = cachedKeyguardManager?.isKeyguardLocked != false
        if (prefs.autoJumpEnabled && pending != null && pending.creatorPackage == pkg &&
            (Build.VERSION.SDK_INT < 31 || pending.isActivity) && interactive && !locked &&
            !repo.state.value.editMode && !repo.isPanelExpanded.value) {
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
        val fullContent = texts.joinToString(" ")
        val code = extractNotificationVerificationCode(fullContent) ?: return
        if (!verificationGate.accept(listOf(pkg, code).hashCode(), android.os.SystemClock.elapsedRealtime())) return
        // OTPs must not enter persistent clipboard history or appear in a Toast preview.
        if (copyTextSafely(applicationContext, "VerificationCode", code, sensitive = true)) {
            Toast.makeText(applicationContext, "已自动复制验证码", Toast.LENGTH_SHORT).show()
        }
    }

    fun reevaluateActiveScenario() {
        val repo = MinusOneRepository.getInstance(this)
        val pkg = repo.currentForegroundPackage.value.ifBlank { _activeWindow.value.packageName }
        if (pkg.isNotBlank()) mainHandler.post { applyScenarioForPackage(pkg, repo) }
    }

    private fun restoreScenario() {
        val sc = systemController
        scenarioTracker.restoreAll({ sc?.setMediaVolumePercent(it) == true }, { sc?.setBrightnessPercent(it) == true })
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
        fun finish(ok: Boolean) {
            if (done.compareAndSet(false, true)) {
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
        mainHandler.postDelayed({ finish(false) }, dur + 900L)
        val accepted = runCatching {
            dispatchGesture(
                gesture,
                object : AccessibilityService.GestureResultCallback() {
                    override fun onCompleted(gestureDescription: android.accessibilityservice.GestureDescription?) {
                        finish(true)
                    }

                    override fun onCancelled(gestureDescription: android.accessibilityservice.GestureDescription?) {
                        finish(false)
                    }
                },
                mainHandler
            )
        }.getOrDefault(false)
        if (!accepted) {
            finish(false)
        }
    }

    override fun performBack(): Boolean = performGlobalAction(GLOBAL_ACTION_BACK)

    override fun performHome(): Boolean = performGlobalAction(GLOBAL_ACTION_HOME)

    override fun performRecents(): Boolean = performGlobalAction(GLOBAL_ACTION_RECENTS)

    override fun performLockScreen(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN)
        } else {
            false
        }
    }

    override fun performScreenshot(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            performGlobalAction(GLOBAL_ACTION_TAKE_SCREENSHOT)
        } else {
            false
        }
    }

    /**
     * Silently captures the full display buffer into a mutable software ARGB_8888 Bitmap on Android 11+ (API 30+)
     * without triggering the system's full-screen screenshot sound/toast/thumbnail UI or MediaProjection dialogs,
     * so RegionScreenshotOverlay can freeze and crop any custom rectangle interactively.
     */
    fun captureSilentScreenBitmap(
        retryOnRateLimit: Boolean = true,
        onResult: (android.graphics.Bitmap?, Int) -> Unit
    ) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            onResult(null, -1)
            return
        }
        try {
            takeScreenshot(
                android.view.Display.DEFAULT_DISPLAY,
                screenshotExecutor,
                object : TakeScreenshotCallback {
                    override fun onSuccess(screenshot: ScreenshotResult) {
                        var hwBitmap: android.graphics.Bitmap? = null
                        val hwBuffer = screenshot.hardwareBuffer
                        try {
                            hwBitmap = android.graphics.Bitmap.wrapHardwareBuffer(hwBuffer, screenshot.colorSpace)
                            val swBitmap = hwBitmap?.copy(android.graphics.Bitmap.Config.ARGB_8888, false)
                            if (swBitmap != null) {
                                mainHandler.post { onResult(swBitmap, 0) }
                            } else {
                                mainHandler.post { onResult(null, ERROR_TAKE_SCREENSHOT_INTERNAL_ERROR) }
                            }
                        } catch (t: Throwable) {
                            Log.e(TAG, "Failed converting HardwareBuffer to ARGB_8888 bitmap", t)
                            mainHandler.post { onResult(null, ERROR_TAKE_SCREENSHOT_INTERNAL_ERROR) }
                        } finally {
                            runCatching { hwBuffer.close() }
                            runCatching { hwBitmap?.recycle() }
                        }
                    }

                    override fun onFailure(errorCode: Int) {
                        if (retryOnRateLimit && errorCode == ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT) {
                            mainHandler.postDelayed({
                                captureSilentScreenBitmap(retryOnRateLimit = false, onResult = onResult)
                            }, 1050L)
                            return
                        }
                        Log.w(TAG, "takeScreenshot failed with errorCode=$errorCode")
                        mainHandler.post { onResult(null, errorCode) }
                    }
                }
            )
        } catch (t: Throwable) {
            Log.e(TAG, "takeScreenshot threw exception", t)
            onResult(null, -2)
        }
    }

    override fun performNotifications(): Boolean = performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS)

    override fun performQuickSettings(): Boolean = performGlobalAction(GLOBAL_ACTION_QUICK_SETTINGS)

    override fun performPowerDialog(): Boolean = performGlobalAction(GLOBAL_ACTION_POWER_DIALOG)

    override fun performSplitScreen(): Boolean = performGlobalAction(GLOBAL_ACTION_TOGGLE_SPLIT_SCREEN)

    override fun performLastApp(): Boolean {
        val success = performRecents()
        if (success) {
            mainHandler.postDelayed({
                performRecents()
            }, 120L)
        }
        return success
    }

    /** Captures a sanitized snapshot of visible text, media bounds, and third-party floating overlay obstructions. */
    suspend fun captureAccessibilitySnapshot(
        timeoutMs: Long = 520L
    ): com.example.globalminusone.screenassistant.AccessibilityScreenSnapshot {
        val advancedConfig = MinusOneRepository.getInstance(this).state.value.advancedConfig
        val prevDepth = inspectionDepth.getAndIncrement()
        val inspecting = prevDepth + 1 > 0
        applyServiceCapabilities(advancedConfig, inspectingScreenNow = inspecting)
        val deadlineMs = android.os.SystemClock.elapsedRealtime() + timeoutMs
        return try {
            captureAccessibilityScreenSnapshot(
                service = this,
                screenSize = captureDisplaySize(),
                tag = TAG,
                justEnabledInspection = (prevDepth == 0)
            ) { pass ->
                val remainingMs = deadlineMs - android.os.SystemClock.elapsedRealtime()
                if (remainingMs <= 0L) null else runBoundedBlockingWork(timeoutMs = remainingMs, block = pass)
            }
        } finally {
            val stillInspecting = inspectionDepth.decrementAndGet().coerceAtLeast(0) > 0
            applyServiceCapabilities(advancedConfig, inspectingScreenNow = stillInspecting)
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
