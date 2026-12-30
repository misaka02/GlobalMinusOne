package com.example.globalminusone.system

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.database.ContentObserver
import android.hardware.camera2.CameraAccessException
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.Settings
import android.widget.Toast
import androidx.core.content.ContextCompat
import com.example.globalminusone.core.async.runCatchingCancellable
import com.example.globalminusone.data.GestureAction
import com.example.globalminusone.data.PanelAnchor
import com.example.globalminusone.data.TriggerSide
import com.example.globalminusone.data.diagnostics.RuntimeLogCategory
import com.example.globalminusone.system.launch.ScreenToolKind
import com.example.globalminusone.system.launch.ScreenToolPreflightDecision
import com.example.globalminusone.system.launch.evaluateScreenToolPreflight
import com.example.globalminusone.system.media.AndroidMediaVolumeBackend
import com.example.globalminusone.system.media.AsyncBrightnessWriter
import com.example.globalminusone.system.media.BrightnessMode
import com.example.globalminusone.system.media.BrightnessState
import com.example.globalminusone.system.media.ForegroundBrightnessOverrideController
import com.example.globalminusone.system.media.MediaVolumeCommitResult
import com.example.globalminusone.system.media.MediaVolumeController
import com.example.globalminusone.system.media.RadioController
import com.example.globalminusone.system.media.SharedBrightnessScaleGuard
import com.example.globalminusone.system.media.WINDOW_BRIGHTNESS_OVERRIDE_NONE
import com.example.globalminusone.system.media.brightnessMode
import com.example.globalminusone.system.media.publicBrightnessValue
import com.example.globalminusone.system.privilege.RootCommandResult
import com.example.globalminusone.system.privilege.RootStatus
import com.example.globalminusone.system.privilege.UserRootSession
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.yield

class SystemController(private val context: Context) {
    /**
     * Routes system/trigger Back gestures to the currently focused embedded app floating window (`小窗`)
     * before falling back to global AccessibilityService Back on the outside foreground app.
     */
    @Volatile
    var activeEmbeddedWindowBackHandler: (() -> Boolean)? = null

    val radios = RadioController(context)
    private val rootControlScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var authorizationJob: Job? = null
    private var shizukuAuthorizationJob: Job? = null
    private val pendingRootAuthCallbacks = mutableListOf<(RootCommandResult) -> Unit>()
    private val pendingShizukuAuthCallbacks = mutableListOf<(Boolean) -> Unit>()
    private val externalAuthorizationMutable = MutableStateFlow(false)
    val externalAuthorizationPending = externalAuthorizationMutable.asStateFlow()
    private var authorizationRequests = 0

    private fun beginExternalAuthorization() {
        authorizationRequests++
        externalAuthorizationMutable.value = true
    }

    private fun endExternalAuthorization() {
        authorizationRequests = (authorizationRequests - 1).coerceAtLeast(0)
        externalAuthorizationMutable.value = authorizationRequests > 0
    }

    fun requestRootAuthorization(onComplete: (RootCommandResult) -> Unit): Job {
        pendingRootAuthCallbacks += onComplete
        authorizationJob?.takeIf { it.isActive }?.let { return it }
        return rootControlScope.launch {
            val needsPrompt = UserRootSession.authorizedEpoch() == null
            if (needsPrompt) beginExternalAuthorization()
            val result = try {
                if (needsPrompt) yield()
                UserRootSession.requestAuthorization()
            } catch (e: CancellationException) {
                pendingRootAuthCallbacks.clear()
                throw e
            } catch (e: Exception) {
                SystemDiagnostics.warn(RuntimeLogCategory.PRIVILEGE, "ROOT_AUTH_REQ_FAIL", "Root 授权请求异常", e)
                RootCommandResult(RootStatus.Error, null, "", "", "Root授权请求失败")
            } finally {
                if (needsPrompt) endExternalAuthorization()
            }
            val callbacks = pendingRootAuthCallbacks.toList()
            pendingRootAuthCallbacks.clear()
            callbacks.forEach { it(result) }
        }.also { authorizationJob = it }
    }

    /** Service scope survives temporarily hiding the Compose panel for the prompt. */
    fun requestShizukuAuthorization(onComplete: (Boolean) -> Unit): Job {
        pendingShizukuAuthCallbacks += onComplete
        shizukuAuthorizationJob?.takeIf { it.isActive }?.let { return it }
        return rootControlScope.launch {
            val needsPrompt = !radios.hasShizukuAuthorization()
            if (needsPrompt) beginExternalAuthorization()
            val granted = try {
                if (needsPrompt) yield()
                radios.requestShizukuAuthorization()
            } catch (e: CancellationException) {
                pendingShizukuAuthCallbacks.clear()
                throw e
            } catch (e: Exception) {
                SystemDiagnostics.warn(RuntimeLogCategory.PRIVILEGE, "SHIZUKU_AUTH_REQ_FAIL", "Shizuku 授权请求异常", e)
                false
            } finally {
                if (needsPrompt) endExternalAuthorization()
            }
            val callbacks = pendingShizukuAuthCallbacks.toList()
            pendingShizukuAuthCallbacks.clear()
            callbacks.forEach { it(granted) }
        }.also { shizukuAuthorizationJob = it }
    }

    fun cancelRootAuthorization() {
        authorizationJob?.cancel()
        authorizationJob = null
        pendingRootAuthCallbacks.clear()
        UserRootSession.revokeAuthorization()
    }

    private val keepAwakeMutable = MutableStateFlow(false)
    val keepAwake = keepAwakeMutable.asStateFlow()
    fun toggleKeepAwake() {
        keepAwakeMutable.value = !keepAwakeMutable.value
    }

    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val cameraManager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
    private val ringerMutable = MutableStateFlow(getRingerModeLabel())
    val ringerModeLabel = ringerMutable.asStateFlow()
    private val ringerReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            ringerMutable.value = getRingerModeLabel()
        }
    }

    private val _isTorchOn = MutableStateFlow(false)
    val isTorchOn: StateFlow<Boolean> = _isTorchOn.asStateFlow()

    private val mainHandler = Handler(Looper.getMainLooper())
    private val brightnessScaleGuard = SharedBrightnessScaleGuard.instance
    private val brightnessOverrideController = ForegroundBrightnessOverrideController()
    private val brightnessWriter = AsyncBrightnessWriter(rootControlScope, writePercent = ::setBrightnessPercent)
    private val overlayBrightnessOverrideMutable = MutableStateFlow(WINDOW_BRIGHTNESS_OVERRIDE_NONE)
    val overlayBrightnessOverride: StateFlow<Float> = overlayBrightnessOverrideMutable.asStateFlow()
    @Volatile
    private var currentForegroundPackage: String = ""
    private val brightnessMutable = MutableStateFlow(readBrightnessState())
    val brightness = brightnessMutable.asStateFlow()
    private val brightnessObserver = object : ContentObserver(mainHandler) {
        override fun onChange(selfChange: Boolean) {
            refreshBrightness()
        }
    }

    @Volatile
    private var cachedTorchCameraId: String? = null

    private fun targetTorchCameraId(): String? {
        cachedTorchCameraId?.let { return it }
        val resolved = runCatchingCancellable {
            val ids = cameraManager.cameraIdList.filter {
                cameraManager.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            }
            ids.firstOrNull {
                cameraManager.getCameraCharacteristics(it).get(CameraCharacteristics.LENS_FACING) ==
                    CameraCharacteristics.LENS_FACING_BACK
            } ?: ids.firstOrNull()
        }.getOrNull()
        if (resolved != null) cachedTorchCameraId = resolved
        return resolved
    }

    private val torchCallback = object : CameraManager.TorchCallback() {
        override fun onTorchModeChanged(cameraId: String, enabled: Boolean) {
            if (cameraId == targetTorchCameraId()) _isTorchOn.value = enabled
        }

        override fun onTorchModeUnavailable(cameraId: String) {
            if (cameraId == targetTorchCameraId()) _isTorchOn.value = false
        }
    }

    init {
        runCatchingCancellable {
            listOf(Settings.System.SCREEN_BRIGHTNESS, Settings.System.SCREEN_BRIGHTNESS_MODE).forEach {
                context.contentResolver.registerContentObserver(Settings.System.getUriFor(it), false, brightnessObserver)
            }
        }.onFailure { err ->
            SystemDiagnostics.warn(RuntimeLogCategory.OVERLAY, "BRIGHTNESS_OBSERVER_REG_FAIL", "注册亮度监听失败", err)
        }
        runCatchingCancellable {
            ContextCompat.registerReceiver(
                context,
                ringerReceiver,
                IntentFilter(AudioManager.RINGER_MODE_CHANGED_ACTION),
                ContextCompat.RECEIVER_NOT_EXPORTED
            )
        }.onFailure { err ->
            SystemDiagnostics.warn(RuntimeLogCategory.OVERLAY, "RINGER_RECEIVER_REG_FAIL", "注册响铃广播监听失败", err)
        }
        runCatchingCancellable {
            cameraManager.registerTorchCallback(torchCallback, mainHandler)
        }.onFailure { err ->
            SystemDiagnostics.warn(RuntimeLogCategory.OVERLAY, "TORCH_CALLBACK_REG_FAIL", "注册闪光灯监听失败", err)
        }
    }

    fun release() {
        runCatchingCancellable { context.contentResolver.unregisterContentObserver(brightnessObserver) }
        clearOverlayBrightnessOverride()
        rootControlScope.cancel()
        radios.release()
        runCatchingCancellable { context.unregisterReceiver(ringerReceiver) }
        runCatchingCancellable {
            cameraManager.unregisterTorchCallback(torchCallback)
        }.onFailure { err ->
            SystemDiagnostics.warn(RuntimeLogCategory.OVERLAY, "TORCH_CALLBACK_UNREG_FAIL", "注销闪光灯监听失败", err)
        }
    }

    /** 统一手势动作执行器 */
    fun executeGestureAction(
        action: GestureAction,
        defaultPanelSide: TriggerSide = TriggerSide.RIGHT,
        onOpenPanelAnchor: ((PanelAnchor) -> Unit)? = null,
        onOpenPanelSide: (TriggerSide) -> Unit
    ): Boolean {
        val anchorOpen = onOpenPanelAnchor
        val openSide: (TriggerSide) -> Unit = { s ->
            anchorOpen?.invoke(PanelAnchor.fromTriggerSide(s)) ?: onOpenPanelSide(s)
        }
        return when (action) {
            GestureAction.NONE -> false
            GestureAction.LEFT_OPEN_NOS -> { openSide(TriggerSide.LEFT); true }
            GestureAction.RIGHT_OPEN_NOS -> { openSide(TriggerSide.RIGHT); true }
            GestureAction.BOTTOM_OPEN_NOS -> {
                anchorOpen?.invoke(PanelAnchor.BOTTOM) ?: onOpenPanelSide(defaultPanelSide)
                true
            }
            GestureAction.BACK -> performBack()
            GestureAction.HOME -> {
                val service = context.currentSystemAccessibilityActions()
                if (service != null && service.performHome()) true else { goHome(); true }
            }
            GestureAction.RECENT -> openRecentApps()
            GestureAction.LAST_APP -> performLastApp()
            GestureAction.NOTIFICATION -> expandNotifications()
            GestureAction.QUICK_SETTINGS -> expandQuickSettings()
            GestureAction.LOCK -> lockScreen()
            GestureAction.POWER -> performPowerDialog()
            GestureAction.SCREENSHOT -> takeScreenshot()
            GestureAction.REGION_SCREENSHOT -> takeRegionScreenshot()
            GestureAction.SCREEN_ASSISTANT -> launchScreenAssistant()
            GestureAction.BREENO_TOUCH -> launchBreenoTouch()
            GestureAction.AI_AGENT -> openAiWindowFromGesture(defaultPanelSide, openSide)
        }
    }

    private fun openAiWindowFromGesture(
        defaultPanelSide: TriggerSide,
        onOpenPanelSide: (TriggerSide) -> Unit
    ): Boolean {
        com.example.globalminusone.system.ai.ScreenCaptureAiBridge.openPanelAiWindow()
        onOpenPanelSide(defaultPanelSide)
        return true
    }

    /** 手电筒开关控制（Android 6.0+ setTorchMode 无需 CAMERA 运行时权限） */
    fun canControlTorch(): Boolean = targetTorchCameraId() != null

    private fun closePanelForSystemUi() {
        context.panelVisibilityRequests().close(context)
    }

    fun toggleTorch(): Boolean {
        val targetCameraId = targetTorchCameraId()
        if (targetCameraId == null) {
            Toast.makeText(context, "未找到可用闪光灯", Toast.LENGTH_SHORT).show()
            return false
        }
        return try {
            val nextState = !_isTorchOn.value
            cameraManager.setTorchMode(targetCameraId, nextState)
            // The torch callback, not an accepted request, supplies the displayed state.
            true
        } catch (e: CameraAccessException) {
            SystemDiagnostics.error(RuntimeLogCategory.OVERLAY, "TORCH_ACCESS_FAIL", "切换闪光灯失败", e)
            Toast.makeText(context, "手电筒开关失败: ${e.message}", Toast.LENGTH_SHORT).show()
            false
        } catch (e: SecurityException) {
            SystemDiagnostics.error(RuntimeLogCategory.OVERLAY, "TORCH_SECURITY_FAIL", "系统限制闪光灯访问", e)
            Toast.makeText(context, "系统限制手电筒访问: ${e.message}", Toast.LENGTH_SHORT).show()
            false
        } catch (e: IllegalArgumentException) {
            SystemDiagnostics.error(RuntimeLogCategory.OVERLAY, "TORCH_ID_INVALID", "无效闪光灯设备ID", e)
            Toast.makeText(context, "未找到可用闪光灯", Toast.LENGTH_SHORT).show()
            false
        }
    }

    /** 音量控制：媒体音量 (0..100) */
    private val mediaVolumeController by lazy {
        MediaVolumeController(AndroidMediaVolumeBackend(audioManager), rootControlScope)
    }

    fun isMediaVolumeFixed(): Boolean = mediaVolumeController.isFixed()
    fun getMediaVolumePercent(): Int = mediaVolumeController.getPercent()
    fun setMediaVolumePercent(percent: Int): Boolean = mediaVolumeController.setPercentSync(percent)
    fun setMediaVolumePercentAsync(percent: Int) = mediaVolumeController.enqueueDragPercent(percent)
    fun commitMediaVolumePercentAsync(percent: Int, onResult: (MediaVolumeCommitResult) -> Unit) =
        mediaVolumeController.commitPercentAsync(percent, onResult)

    fun openSystemVolumePanel() = mediaVolumeController.openSystemVolumePanel()

    /** 亮度与设置修改权限控制 */
    fun canWriteSettings(): Boolean = Settings.System.canWrite(context)

    fun requestWriteSettingsPermission() {
        openSystemSettingsIntent(
            action = Settings.ACTION_MANAGE_WRITE_SETTINGS,
            code = "WRITE_SETTINGS_OPEN_FAIL",
            dataUri = Uri.parse("package:${context.packageName}"),
            successToast = "请先授予修改系统设置权限"
        )
    }

    fun getBrightnessPercent(): Int? = readBrightnessState().percent

    private fun readBrightnessRaw(): Int? = runCatchingCancellable {
        Settings.System.getInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS)
    }.getOrNull().also { brightnessScaleGuard.observeRaw(it) }

    private fun readBrightnessResourceBound(name: String): Int? = runCatchingCancellable {
        val id = context.resources.getIdentifier(name, "integer", "android")
        if (id == 0) null else context.resources.getInteger(id)
    }.getOrNull()

    private fun readBrightnessMode(): BrightnessMode = brightnessMode(
        runCatchingCancellable {
            Settings.System.getInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS_MODE)
        }.getOrNull()
    )

    private fun readBrightnessState() = BrightnessState(
        brightnessScaleGuard.percent(
            readBrightnessRaw(),
            readBrightnessResourceBound("config_screenBrightnessSettingMinimum"),
            readBrightnessResourceBound("config_screenBrightnessSettingMaximum")
        ),
        readBrightnessMode(),
        canWriteSettings()
    )

    fun onForegroundPackageChanged(packageName: String) {
        currentForegroundPackage = packageName
        overlayBrightnessOverrideMutable.value = brightnessOverrideController.onForegroundPackageChanged(packageName)
    }

    fun clearOverlayBrightnessOverride() {
        overlayBrightnessOverrideMutable.value = brightnessOverrideController.clear()
    }

    fun refreshBrightness() {
        val raw = readBrightnessRaw()
        val state = BrightnessState(
            brightnessScaleGuard.percent(
                raw,
                readBrightnessResourceBound("config_screenBrightnessSettingMinimum"),
                readBrightnessResourceBound("config_screenBrightnessSettingMaximum")
            ),
            readBrightnessMode(),
            canWriteSettings()
        )
        brightnessMutable.value = state
        overlayBrightnessOverrideMutable.value = brightnessOverrideController.onSystemBrightnessObserved(raw, state.mode)
    }

    fun useManualBrightness(): Boolean {
        // Changing the mode is explicit. Never write a guessed old level on entry.
        val current = readBrightnessState()
        brightnessMutable.value = current
        if (!current.permitted || current.percent == null || !current.modeKnown) return false
        if (current.mode == BrightnessMode.MANUAL) return true
        val changed = runCatchingCancellable {
            Settings.System.putInt(
                context.contentResolver,
                Settings.System.SCREEN_BRIGHTNESS_MODE,
                Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL
            )
        }.onFailure { e ->
            SystemDiagnostics.error(RuntimeLogCategory.OVERLAY, "BRIGHTNESS_MODE_WRITE_FAIL", "切换手动亮度模式失败", e)
        }.getOrDefault(false)
        refreshBrightness()
        return changed && brightnessMutable.value.mode == BrightnessMode.MANUAL
    }

    fun setBrightnessPercentAsync(percent: Int) = brightnessWriter.enqueue(percent)
    fun commitBrightnessPercentAsync(percent: Int, onResult: (Boolean) -> Unit) = brightnessWriter.commit(percent, onResult)

    fun setBrightnessPercent(percent: Int): Boolean {
        val current = readBrightnessState()
        brightnessMutable.value = current
        if (!current.canWrite) return false
        return try {
            val brightnessValue = publicBrightnessValue(percent)
            val appliedOverride = brightnessOverrideController.onSliderApplied(
                percent = percent,
                writtenSystemRaw = brightnessValue,
                foregroundPackage = currentForegroundPackage
            )
            val written = Settings.System.putInt(
                context.contentResolver,
                Settings.System.SCREEN_BRIGHTNESS,
                brightnessValue
            )
            if (written) {
                overlayBrightnessOverrideMutable.value = appliedOverride
            } else {
                clearOverlayBrightnessOverride()
            }
            refreshBrightness()
            written && readBrightnessRaw() == brightnessValue
        } catch (e: Exception) {
            clearOverlayBrightnessOverride()
            SystemDiagnostics.error(RuntimeLogCategory.OVERLAY, "BRIGHTNESS_WRITE_FAIL", "设置屏幕亮度失败", e)
            false
        }
    }

    // Compatibility query for the existing auto-mode tile, never a manual-write gate.
    fun isAutoBrightnessEnabled(): Boolean = readBrightnessMode() == BrightnessMode.AUTOMATIC

    fun toggleAutoBrightness(): Boolean {
        if (!canWriteSettings()) {
            requestWriteSettingsPermission()
            return false
        }
        return try {
            val current = readBrightnessState()
            brightnessMutable.value = current
            val nextMode = when (current.mode) {
                BrightnessMode.AUTOMATIC -> Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL
                BrightnessMode.MANUAL -> Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC
                BrightnessMode.UNKNOWN -> return false
            }
            val changed = Settings.System.putInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS_MODE, nextMode)
            if (changed && nextMode == Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC) {
                clearOverlayBrightnessOverride()
            }
            refreshBrightness()
            changed && brightnessMutable.value.mode == brightnessMode(nextMode)
        } catch (e: Exception) {
            SystemDiagnostics.error(RuntimeLogCategory.OVERLAY, "AUTO_BRIGHTNESS_TOGGLE_FAIL", "切换自动亮度失败", e)
            false
        }
    }

    fun isAutoRotateEnabled(): Boolean = try {
        Settings.System.getInt(context.contentResolver, Settings.System.ACCELEROMETER_ROTATION) == 1
    } catch (_: Exception) {
        false
    }

    fun toggleAutoRotate(): Boolean {
        if (!canWriteSettings()) {
            requestWriteSettingsPermission()
            return false
        }
        return try {
            val nextMode = if (isAutoRotateEnabled()) 0 else 1
            Settings.System.putInt(context.contentResolver, Settings.System.ACCELEROMETER_ROTATION, nextMode) &&
                isAutoRotateEnabled() == (nextMode == 1)
        } catch (e: Exception) {
            SystemDiagnostics.error(RuntimeLogCategory.OVERLAY, "AUTO_ROTATE_TOGGLE_FAIL", "切换自动旋转失败", e)
            false
        }
    }

    /** 响铃模式 */
    fun getRingerModeLabel(): String = when (audioManager.ringerMode) {
        AudioManager.RINGER_MODE_NORMAL -> "响铃"
        AudioManager.RINGER_MODE_VIBRATE -> "震动"
        AudioManager.RINGER_MODE_SILENT -> "静音"
        else -> "响铃"
    }

    fun cycleRingerMode(): String {
        val next = when (audioManager.ringerMode) {
            AudioManager.RINGER_MODE_NORMAL -> AudioManager.RINGER_MODE_VIBRATE
            AudioManager.RINGER_MODE_VIBRATE -> AudioManager.RINGER_MODE_SILENT
            else -> AudioManager.RINGER_MODE_NORMAL
        }
        setRingerModeConfirmed(next)
        return getRingerModeLabel()
    }

    fun toggleMute() {
        setRingerModeConfirmed(
            if (audioManager.ringerMode == AudioManager.RINGER_MODE_SILENT) AudioManager.RINGER_MODE_NORMAL
            else AudioManager.RINGER_MODE_SILENT
        )
    }

    fun toggleVibrate() {
        setRingerModeConfirmed(
            if (audioManager.ringerMode == AudioManager.RINGER_MODE_VIBRATE) AudioManager.RINGER_MODE_NORMAL
            else AudioManager.RINGER_MODE_VIBRATE
        )
    }

    private fun setRingerModeConfirmed(mode: Int): Boolean = try {
        audioManager.ringerMode = mode
        ringerMutable.value = getRingerModeLabel()
        (audioManager.ringerMode == mode).also {
            if (!it) Toast.makeText(context, "声音模式未变更", Toast.LENGTH_SHORT).show()
        }
    } catch (e: SecurityException) {
        SystemDiagnostics.warn(RuntimeLogCategory.OVERLAY, "RINGER_MODE_DENIED", "系统拒绝修改声音模式", e)
        Toast.makeText(context, "系统未允许修改此声音模式，未进行切换", Toast.LENGTH_SHORT).show()
        false
    } catch (e: Exception) {
        SystemDiagnostics.warn(RuntimeLogCategory.OVERLAY, "RINGER_MODE_FAIL", "声音模式切换失败", e)
        Toast.makeText(context, "声音模式切换失败", Toast.LENGTH_SHORT).show()
        false
    }

    fun promptAccessibilityPermission() {
        val autoJump = com.example.globalminusone.data.MinusOneRepository.getInstance(context)
            .state.value.advancedConfig.autoJumpAccessibility
        Toast.makeText(
            context,
            if (autoJump) "请先开启辅助服务，即将打开设置" else "请先在系统设置中开启辅助服务",
            Toast.LENGTH_SHORT
        ).show()
        if (!autoJump) return
        openSystemSettingsIntent(
            action = Settings.ACTION_ACCESSIBILITY_SETTINGS,
            code = "A11Y_SETTINGS_OPEN_FAIL"
        )
    }

    private inline fun dispatchAccessibilityAction(perform: (SystemAccessibilityActions) -> Boolean): Boolean {
        val service = context.currentSystemAccessibilityActions()
        return if (service != null) {
            perform(service)
        } else {
            promptAccessibilityPermission()
            false
        }
    }

    fun performBack(): Boolean {
        if (activeEmbeddedWindowBackHandler?.invoke() == true) return true
        return dispatchAccessibilityAction { it.performBack() }
    }

    fun performPowerDialog(): Boolean = dispatchAccessibilityAction { it.performPowerDialog() }
    fun performLastApp(): Boolean = dispatchAccessibilityAction { it.performLastApp() }
    fun lockScreen(): Boolean = dispatchAccessibilityAction { it.performLockScreen() }
    fun takeScreenshot(): Boolean = dispatchAccessibilityAction { it.performScreenshot() }
    fun openRecentApps(): Boolean = dispatchAccessibilityAction { it.performRecents() }

    /**
     * Triggers GlobalMinusOne's interactive Region Screenshot (`区域截屏`) overlay via OverlayService
     * instead of calling the OS full-screen screenshot action.
     */
    fun takeRegionScreenshot(): Boolean = launchScreenToolFromController(ScreenToolKind.REGION_SCREENSHOT)

    /** Triggers GlobalMinusOne's built-in Screen Assistant (识字 / 原位翻译 / 提图). */
    fun launchScreenAssistant(): Boolean = launchScreenToolFromController(ScreenToolKind.SCREEN_ASSISTANT)

    private fun launchScreenToolFromController(kind: ScreenToolKind): Boolean {
        val decision = evaluateScreenToolPreflight(
            kind = kind,
            canDrawOverlays = Settings.canDrawOverlays(context),
            hasAccessibilityService = context.currentSystemAccessibilityActions() != null,
            hasPrivilegedCapture = context.screenToolRequests().supportsPrivilegedScreenCapture(context),
            checkOverlayFirst = false
        )
        return when (decision) {
            is ScreenToolPreflightDecision.MissingCaptureChannel -> {
                closePanelForSystemUi()
                promptAccessibilityPermission()
                false
            }
            is ScreenToolPreflightDecision.MissingOverlayPermission -> {
                Toast.makeText(context, decision.toastMessage, Toast.LENGTH_SHORT).show()
                false
            }
            ScreenToolPreflightDecision.Proceed -> when (kind) {
                ScreenToolKind.REGION_SCREENSHOT -> context.screenToolRequests().regionScreenshot(context)
                ScreenToolKind.SCREEN_ASSISTANT -> context.screenToolRequests().screenAssistant(context)
            }
        }
    }

    /** Requests the actual ColorOS screen-recognition entry; never substitutes the built-in assistant. */
    fun launchBreenoTouch(): Boolean {
        context.screenToolRequests().breenoTouch(context)
        return true
    }

    fun expandNotifications(): Boolean {
        val service = context.currentSystemAccessibilityActions()
        if (service != null && service.performNotifications()) return true
        if (expandStatusBarViaReflection("expandNotificationsPanel", "STATUSBAR_NOTIF_REFLECT_FAIL")) return true
        if (service == null) promptAccessibilityPermission()
        return false
    }

    fun expandQuickSettings(): Boolean {
        val service = context.currentSystemAccessibilityActions()
        if (service != null && service.performQuickSettings()) return true
        if (expandStatusBarViaReflection("expandSettingsPanel", "STATUSBAR_QS_REFLECT_FAIL")) return true
        if (service == null) promptAccessibilityPermission()
        return false
    }

    private fun expandStatusBarViaReflection(methodName: String, diagnosticCode: String): Boolean = try {
        @SuppressLint("WrongConstant")
        val statusBarService = context.getSystemService("statusbar")
        val statusBarManager = Class.forName("android.app.StatusBarManager")
        val expandMethod = statusBarManager.getMethod(methodName)
        expandMethod.invoke(statusBarService)
        true
    } catch (e: Exception) {
        SystemDiagnostics.warn(RuntimeLogCategory.OVERLAY, diagnosticCode, "反射展开状态栏($methodName)失败", e)
        false
    }

    fun goHome() {
        try {
            val intent = Intent(Intent.ACTION_MAIN)
                .addCategory(Intent.CATEGORY_HOME)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
        } catch (e: Exception) {
            SystemDiagnostics.error(RuntimeLogCategory.OVERLAY, "GO_HOME_FAIL", "返回桌面失败", e)
        }
    }

    private fun openSystemSettingsIntent(
        action: String,
        code: String,
        dataUri: Uri? = null,
        fallbackAction: String? = null,
        successToast: String? = null
    ): Boolean {
        closePanelForSystemUi()
        val primary = Intent(action).apply {
            if (dataUri != null) data = dataUri
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val opened = runCatchingCancellable {
            context.startActivity(primary)
            true
        }.getOrElse { primaryErr ->
            if (fallbackAction != null) {
                runCatchingCancellable {
                    context.startActivity(Intent(fallbackAction).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    true
                }.getOrElse { fallbackErr ->
                    SystemDiagnostics.error(RuntimeLogCategory.OVERLAY, code, "打开系统设置($action/$fallbackAction)失败", fallbackErr)
                    false
                }
            } else {
                SystemDiagnostics.error(RuntimeLogCategory.OVERLAY, code, "打开系统设置($action)失败", primaryErr)
                false
            }
        }
        if (opened && !successToast.isNullOrBlank()) {
            Toast.makeText(context, successToast, Toast.LENGTH_SHORT).show()
        }
        return opened
    }

    fun openLocationSettings() {
        openSystemSettingsIntent(Settings.ACTION_LOCATION_SOURCE_SETTINGS, "LOCATION_SETTINGS_OPEN_FAIL")
    }

    fun openHotspotSettings() {
        openSystemSettingsIntent(
            action = "android.settings.WIFI_AP_SETTINGS",
            code = "HOTSPOT_SETTINGS_OPEN_FAIL",
            fallbackAction = Settings.ACTION_WIRELESS_SETTINGS
        )
    }

    fun openNfcSettings() {
        openSystemSettingsIntent(Settings.ACTION_NFC_SETTINGS, "NFC_SETTINGS_OPEN_FAIL")
    }

    fun openAirplaneModeSettings() {
        openSystemSettingsIntent(Settings.ACTION_AIRPLANE_MODE_SETTINGS, "AIRPLANE_SETTINGS_OPEN_FAIL")
    }

    fun launchVoiceAssistant() {
        val candidates = listOf(
            Intent(Intent.ACTION_VOICE_COMMAND),
            Intent(Intent.ACTION_ASSIST),
            Intent("android.intent.action.VOICE_ASSIST")
        )
        var lastError: Exception? = null
        for (candidate in candidates) {
            try {
                context.startActivity(candidate.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                return
            } catch (e: Exception) {
                lastError = e
            }
        }
        SystemDiagnostics.warn(RuntimeLogCategory.OVERLAY, "VOICE_ASSIST_UNAVAILABLE", "未找到可用语音助手入口", lastError)
        Toast.makeText(context, "未找到可用的语音助手应用", Toast.LENGTH_SHORT).show()
    }

    /** 剪贴板与触觉反馈 */
    fun readCurrentClipboardText(): String? = try {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        val clip = clipboard?.primaryClip
        if (clip == null || isSensitiveClipDescription(clip.description)) {
            null
        } else {
            val text = clip.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString()
            if (text != null && isLocallyRecordedSensitiveText(text)) null else text
        }
    } catch (e: Exception) {
        SystemDiagnostics.error(RuntimeLogCategory.OVERLAY, "CLIPBOARD_READ_FAIL", "读取剪贴板失败", e)
        null
    }

    fun copyToClipboard(label: String, text: String): Boolean =
        copyTextWithToast(context, label, text, successMessage = "已复制到剪贴板")

    internal fun copyToClipboardSilentStatus(label: String, text: String): ClipboardCopyStatus =
        copyTextWithStatus(context, label, text)

    @Suppress("DEPRECATION")
    fun performTickHaptic(useSystemVibrate: Boolean = false) {
        try {
            val effect = if (useSystemVibrate && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                VibrationEffect.createPredefined(VibrationEffect.EFFECT_CLICK)
            } else {
                VibrationEffect.createOneShot(if (useSystemVibrate) 28L else 18L, VibrationEffect.DEFAULT_AMPLITUDE)
            }
            val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                (context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)?.defaultVibrator
                    ?: context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            } else {
                context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                vibrator?.vibrate(effect, VibrationAttributes.Builder().setUsage(VibrationAttributes.USAGE_TOUCH).build())
            } else {
                vibrator?.vibrate(effect)
            }
        } catch (e: Exception) {
            SystemDiagnostics.warnThrottled(RuntimeLogCategory.OVERLAY, "HAPTIC_VIBRATE_FAIL", "触觉震动调用失败", e)
        }
    }
}
