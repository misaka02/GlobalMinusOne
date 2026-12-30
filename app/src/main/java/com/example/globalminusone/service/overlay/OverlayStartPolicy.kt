package com.example.globalminusone.service.overlay

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.example.globalminusone.R
import com.example.globalminusone.data.diagnostics.AppRuntimeLogStore
import com.example.globalminusone.data.diagnostics.RuntimeLogCategory
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/** Explicit result returned when launching or toggling the overlay service from an external entry point. */
internal enum class OverlayStartReceipt {
    ALREADY_SHOWN,
    REQUEST_ACCEPTED,
    MISSING_PERMISSION,
    SERVICE_DISABLED,
    REQUEST_REJECTED;

    val accepted: Boolean
        get() = this == ALREADY_SHOWN || this == REQUEST_ACCEPTED
}

internal data class OverlayTileSnapshot(
    val active: Boolean,
    val subtitle: String
)

internal fun resolveOverlayTileSnapshot(
    overlayGranted: Boolean,
    serviceEnabled: Boolean,
    isServiceRunning: Boolean,
    isPanelExpanded: Boolean
): OverlayTileSnapshot = when {
    !overlayGranted -> OverlayTileSnapshot(active = false, subtitle = "缺少悬浮窗权限")
    !serviceEnabled -> OverlayTileSnapshot(active = false, subtitle = "服务已关闭")
    isServiceRunning && isPanelExpanded -> OverlayTileSnapshot(active = true, subtitle = "面板已展开")
    isServiceRunning -> OverlayTileSnapshot(active = true, subtitle = "运行中 · 点击呼出")
    else -> OverlayTileSnapshot(active = false, subtitle = "未就绪 · 点击启动")
}

internal enum class TileCollapseStrategy {
    ACCESSIBILITY_GLOBAL_ACTION,
    TRAMPOLINE_ACTIVITY
}

internal fun resolveTileCollapseStrategy(
    sdkInt: Int,
    accessibilityDismissAvailable: Boolean
): TileCollapseStrategy = if (
    sdkInt >= android.os.Build.VERSION_CODES.S && accessibilityDismissAvailable
) {
    TileCollapseStrategy.ACCESSIBILITY_GLOBAL_ACTION
} else {
    TileCollapseStrategy.TRAMPOLINE_ACTIVITY
}

internal const val EXTRA_FORCE_SETTINGS = "force_settings"

internal fun buildForceSettingsIntent(context: Context): Intent =
    context.overlayHostBridgeOrNull()?.createForceSettingsIntent(context)
        ?: context.packageManager?.getLaunchIntentForPackage(context.packageName)?.apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            putExtra(EXTRA_FORCE_SETTINGS, true)
        }
        ?: Intent(Intent.ACTION_MAIN).apply {
            addCategory(Intent.CATEGORY_LAUNCHER)
            setPackage(context.packageName)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            putExtra(EXTRA_FORCE_SETTINGS, true)
        }

internal fun shouldFinishSettingsOnReturn(
    canOpen: Boolean,
    receipt: OverlayStartReceipt?,
    windowsReady: Boolean = true
): Boolean = canOpen && receipt?.accepted == true && windowsReady

internal fun isOverlayCoreWindowsReady(
    windowHostReady: Boolean,
    panelRegistered: Boolean,
    serviceEnabled: Boolean,
    canDrawOverlays: Boolean,
    triggerReady: Boolean
): Boolean {
    if (!windowHostReady || !panelRegistered || !triggerReady) return false
    return serviceEnabled && canDrawOverlays
}

internal fun reportOverlayStartRejected(
    context: Context,
    tag: String,
    failure: RuntimeException,
    silentOnReject: Boolean = false,
    onClearRunning: () -> Unit
) {
    AppRuntimeLogStore.warn(
        RuntimeLogCategory.OVERLAY,
        "FGS_START_REJECTED",
        "$tag ${failure.javaClass.simpleName}: ${failure.message.orEmpty().take(120)}"
    )
    onClearRunning()
    if (!silentOnReject) {
        val appContext = context.applicationContext
        ContextCompat.getMainExecutor(appContext).execute {
            Toast.makeText(appContext, "系统未允许启动悬浮服务，请回到应用后重试", Toast.LENGTH_LONG).show()
        }
    }
}

internal fun stopOverlayAfterRequestRejected(
    context: Context,
    tag: String,
    serviceClass: Class<*>,
    failure: RuntimeException,
    onClearRunning: () -> Unit
) {
    AppRuntimeLogStore.warn(
        RuntimeLogCategory.OVERLAY,
        "FGS_STOP_DIRECT_FALLBACK",
        "$tag ${failure.javaClass.simpleName}: ${failure.message.orEmpty().take(120)}"
    )
    // A rejected foreground request has no startId to acknowledge. Preserve
    // the ability to stop our own service without starting/restarting it.
    context.stopService(Intent(context, serviceClass))
    onClearRunning()
}

internal data class OverlayCommandOutcome(val sequence: Long = 0L, val ready: Boolean = false)

internal object OverlayStartOutcomeBus {
    private val sequence = AtomicLong(0L)
    private val _outcome = MutableStateFlow(OverlayCommandOutcome())
    val outcome: StateFlow<OverlayCommandOutcome> = _outcome.asStateFlow()

    fun currentSequence(): Long = sequence.get()

    fun publish(ready: Boolean) {
        _outcome.value = OverlayCommandOutcome(sequence.incrementAndGet(), ready)
    }
}

internal suspend fun awaitOverlayStartReady(
    receipt: OverlayStartReceipt,
    baselineSequence: Long,
    isAlreadyReady: () -> Boolean,
    outcomeFlow: Flow<OverlayCommandOutcome>,
    timeoutMs: Long = 2_000L
): Boolean {
    if (receipt == OverlayStartReceipt.ALREADY_SHOWN) return true
    if (receipt != OverlayStartReceipt.REQUEST_ACCEPTED) return false
    return withTimeoutOrNull(timeoutMs) {
        outcomeFlow.first { it.sequence > baselineSequence }.ready
    } ?: isAlreadyReady()
}

/** A delivered foreground start must be acknowledged even when it only requests a stop. */
internal fun handleOverlayStart(
    startId: Int,
    shouldRun: Boolean,
    assertForeground: () -> Unit,
    prepareWindows: () -> Boolean,
    publishRunning: (Boolean) -> Unit,
    stopById: (Int) -> Boolean,
    onFailure: (Exception) -> Unit
): Boolean {
    try {
        assertForeground()
        if (shouldRun && prepareWindows()) {
            publishRunning(true)
            return true
        }
    } catch (failure: Exception) {
        onFailure(failure)
    }
    publishRunning(false)
    // A newer queued request must not be stopped by an older stop/failure.
    stopById(startId)
    return false
}

private fun resolveOverlayAppLabel(context: Context): String =
    runCatching { context.getString(R.string.app_name) }.getOrNull()?.takeIf { it.isNotBlank() } ?: "全局负一屏"

internal fun createOverlayForegroundChannel(context: Context, channelId: String) {
    val appLabel = resolveOverlayAppLabel(context)
    val channel = NotificationChannel(channelId, "${appLabel}常驻服务", NotificationManager.IMPORTANCE_LOW).apply {
        description = "维持${appLabel}边缘手势与桌面小部件运行"
        setShowBadge(false)
    }
    context.getSystemService(NotificationManager::class.java)?.createNotificationChannel(channel)
}

internal fun buildOverlayForegroundNotification(
    context: Context,
    serviceClass: Class<*>,
    channelId: String,
    toggleAction: String
): Notification {
    val appLabel = resolveOverlayAppLabel(context)
    val mainIntent = buildForceSettingsIntent(context)
    val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    val mainPi = PendingIntent.getActivity(context, 0, mainIntent, flags)
    val togglePi = PendingIntent.getService(context, 1, Intent(context, serviceClass).setAction(toggleAction), flags)
    return NotificationCompat.Builder(context, channelId)
        .setContentTitle("${appLabel}运行中")
        .setContentText("从屏幕边缘向内轻扫即可呼出负一屏")
        .setSmallIcon(R.mipmap.ic_launcher)
        .setContentIntent(mainPi)
        .addAction(0, "立即呼出负一屏", togglePi)
        .setOngoing(true)
        .setPriority(NotificationCompat.PRIORITY_LOW)
        .build()
}

internal fun dispatchOverlayForegroundCommand(
    context: Context,
    serviceClass: Class<*>,
    action: String,
    serviceEnabled: Boolean,
    isServiceRunning: Boolean,
    isPanelExpanded: Boolean,
    silentOnReject: Boolean,
    isCaptureAction: Boolean,
    openPanelAction: String,
    extraConfigurer: ((Intent) -> Unit)? = null,
    onRejected: (RuntimeException, Boolean) -> Unit
): OverlayStartReceipt {
    if (!Settings.canDrawOverlays(context)) {
        if (isCaptureAction) Toast.makeText(context, "请先启用全局负一屏服务并授权悬浮窗", Toast.LENGTH_SHORT).show()
        return OverlayStartReceipt.MISSING_PERMISSION
    }
    if (!serviceEnabled) {
        if (isCaptureAction) Toast.makeText(context, "请先启用全局负一屏服务并授权悬浮窗", Toast.LENGTH_SHORT).show()
        return OverlayStartReceipt.SERVICE_DISABLED
    }
    if (action == openPanelAction && isServiceRunning && isPanelExpanded) return OverlayStartReceipt.ALREADY_SHOWN
    val intent = Intent(context, serviceClass).setAction(action).apply { extraConfigurer?.invoke(this) }
    return try {
        ContextCompat.startForegroundService(context, intent)
        OverlayStartReceipt.REQUEST_ACCEPTED
    } catch (failure: SecurityException) {
        onRejected(failure, silentOnReject)
        OverlayStartReceipt.REQUEST_REJECTED
    } catch (failure: IllegalStateException) {
        onRejected(failure, silentOnReject)
        OverlayStartReceipt.REQUEST_REJECTED
    }
}

internal fun isOverlayNotificationAllowed(
    sdkInt: Int,
    postNotificationsGranted: Boolean,
    notificationsEnabled: Boolean
): Boolean = notificationsEnabled && (sdkInt < android.os.Build.VERSION_CODES.TIRAMISU || postNotificationsGranted)

internal fun hasOverlayNotificationPermission(context: Context): Boolean {
    val notificationsEnabled = androidx.core.app.NotificationManagerCompat.from(context).areNotificationsEnabled()
    val runtimeGranted = android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.TIRAMISU ||
        ContextCompat.checkSelfPermission(context, android.Manifest.permission.POST_NOTIFICATIONS) ==
        android.content.pm.PackageManager.PERMISSION_GRANTED
    return isOverlayNotificationAllowed(android.os.Build.VERSION.SDK_INT, runtimeGranted, notificationsEnabled)
}
