package com.example.globalminusone

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import android.os.Build
import android.widget.Toast
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.policy.WidgetBindingPolicy
import com.example.globalminusone.service.overlay.WidgetAuthorizationGuard
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

internal enum class WidgetSavePhase { IDLE, FLUSHING, SUCCEEDED, FAILED }

internal data class WidgetSaveStatus(
    val appWidgetId: Int = AppWidgetManager.INVALID_APPWIDGET_ID,
    val phase: WidgetSavePhase = WidgetSavePhase.IDLE
)

internal object WidgetSaveCoordinator {
    private val lock = Any()
    private var scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _status = MutableStateFlow(WidgetSaveStatus())
    val status: StateFlow<WidgetSaveStatus> = _status.asStateFlow()

    fun isTracked(appWidgetId: Int): Boolean = synchronized(lock) {
        val cur = _status.value
        cur.appWidgetId == appWidgetId && cur.phase != WidgetSavePhase.IDLE
    }

    fun startOrRetryFlush(
        appWidgetId: Int,
        flush: () -> Boolean,
        onSucceeded: () -> Unit
    ) {
        synchronized(lock) {
            val cur = _status.value
            val busyOrDone = cur.phase == WidgetSavePhase.FLUSHING || cur.phase == WidgetSavePhase.SUCCEEDED
            if (cur.appWidgetId == appWidgetId && busyOrDone) return
            _status.value = WidgetSaveStatus(appWidgetId, WidgetSavePhase.FLUSHING)
        }
        scope.launch {
            val flushed = runCatching { flush() }.getOrDefault(false)
            if (flushed) runCatching { onSucceeded() }
            synchronized(lock) {
                val cur = _status.value
                if (cur.appWidgetId == appWidgetId && cur.phase == WidgetSavePhase.FLUSHING) {
                    val nextPhase = if (flushed) WidgetSavePhase.SUCCEEDED else WidgetSavePhase.FAILED
                    _status.value = WidgetSaveStatus(appWidgetId, nextPhase)
                }
            }
        }
    }

    fun consume(appWidgetId: Int? = null) {
        synchronized(lock) {
            if (appWidgetId == null || _status.value.appWidgetId == appWidgetId) {
                _status.value = WidgetSaveStatus()
            }
        }
    }

    internal fun resetForTest(testDispatcher: CoroutineDispatcher = Dispatchers.IO) {
        synchronized(lock) {
            scope.cancel()
            scope = CoroutineScope(SupervisorJob() + testDispatcher)
            _status.value = WidgetSaveStatus()
        }
    }
}

internal class WidgetPickerEntry(
    val providerInfo: AppWidgetProviderInfo,
    val widgetLabel: String,
    val appName: String,
    val packageName: String,
    val iconDrawable: Drawable?,
    val minWidthDp: Int,
    val minHeightDp: Int
)

internal fun loadInstalledWidgetEntries(context: Context): List<WidgetPickerEntry> {
    val appWidgetManager = AppWidgetManager.getInstance(context)
    val pm = context.packageManager
    val installed = runCatching { appWidgetManager.installedProviders ?: emptyList() }.getOrDefault(emptyList())
    return installed.mapNotNull { provider ->
        val features = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) provider.widgetFeatures else 0
        if (WidgetBindingPolicy.shouldHideFromWidgetPicker(Build.VERSION.SDK_INT, features)) return@mapNotNull null
        runCatching {
            val pkgName = provider.provider.packageName
            val appInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getApplicationInfo(pkgName, PackageManager.ApplicationInfoFlags.of(0L))
            } else {
                @Suppress("DEPRECATION")
                pm.getApplicationInfo(pkgName, 0)
            }
            val appName = pm.getApplicationLabel(appInfo).toString()
            val widgetLabel = runCatching { provider.loadLabel(pm).ifBlank { appName } }.getOrDefault(appName)
            WidgetPickerEntry(provider, widgetLabel, appName, pkgName, null, provider.minWidth, provider.minHeight)
        }.getOrNull()
    }.sortedWith(compareBy({ it.appName }, { it.widgetLabel }))
}

internal fun startWidgetSaveFlush(context: Context, repository: MinusOneRepository, appWidgetId: Int) {
    val appCtx = context.applicationContext
    WidgetSaveCoordinator.startOrRetryFlush(
        appWidgetId = appWidgetId,
        flush = repository::flushPendingPersistence,
        onSucceeded = { WidgetAuthorizationGuard.unmarkAuthorizing(appCtx, appWidgetId) }
    )
}

internal suspend fun observeWidgetSaveOutcomes(
    context: Context,
    pendingIdProvider: () -> Int?,
    onFinished: () -> Unit
) {
    var lastFailedId: Int? = null
    WidgetSaveCoordinator.status.collect { st ->
        val activeId = pendingIdProvider() ?: return@collect
        if (st.appWidgetId == activeId) {
            when (st.phase) {
                WidgetSavePhase.SUCCEEDED -> {
                    WidgetAuthorizationGuard.unmarkAuthorizing(context, activeId)
                    WidgetSaveCoordinator.consume(activeId)
                    Toast.makeText(context, "已添加小部件", Toast.LENGTH_SHORT).show()
                    onFinished()
                }
                WidgetSavePhase.FAILED -> if (lastFailedId != activeId) {
                    lastFailedId = activeId
                    Toast.makeText(context, "小部件配置落盘失败，请检查存储空间后重试", Toast.LENGTH_LONG).show()
                }
                WidgetSavePhase.FLUSHING -> lastFailedId = null
                WidgetSavePhase.IDLE -> Unit
            }
        }
    }
}
