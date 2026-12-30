package com.example.globalminusone.service.overlay

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.core.content.ContextCompat
import com.example.globalminusone.data.diagnostics.AppRuntimeLogStore
import com.example.globalminusone.data.diagnostics.RuntimeLogCategory

/**
 * Owns the dynamic system broadcast receivers registered by `OverlayService` (package changes and
 * wall-clock/timezone changes) with idempotent registration and guaranteed leak-free teardown.
 */
internal class OverlaySystemReceiverRegistry(
    private val registerReceiver: (BroadcastReceiver, IntentFilter) -> Unit,
    private val unregisterReceiver: (BroadcastReceiver) -> Unit,
    private val onPackageChanged: (String) -> Unit,
    private val onTimeChanged: () -> Unit,
    private val onFailure: (code: String, failure: Exception) -> Unit = { code, failure ->
        AppRuntimeLogStore.warn(
            RuntimeLogCategory.OVERLAY,
            code,
            "${failure.javaClass.simpleName}: ${failure.message.orEmpty().take(120)}"
        )
    },
    private val createPackageFilter: () -> IntentFilter = {
        IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED)
            addAction(Intent.ACTION_PACKAGE_REMOVED)
            addAction(Intent.ACTION_PACKAGE_REPLACED)
            addDataScheme("package")
        }
    },
    private val createTimeFilter: () -> IntentFilter = {
        IntentFilter().apply {
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
        }
    }
) {
    private var packageRegistered = false
    private var timeRegistered = false

    val isPackageReceiverRegistered: Boolean get() = packageRegistered
    val isTimeReceiverRegistered: Boolean get() = timeRegistered

    private val packageChangeReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            handlePackageBroadcast(intent?.action, intent?.data?.schemeSpecificPart)
        }
    }

    private val timeChangeReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            handleTimeBroadcast(intent?.action)
        }
    }

    internal fun handlePackageBroadcast(action: String?, packageName: String?) {
        val pkg = packageName?.trim().orEmpty()
        if (pkg.isEmpty()) return
        when (action) {
            Intent.ACTION_PACKAGE_ADDED,
            Intent.ACTION_PACKAGE_REMOVED,
            Intent.ACTION_PACKAGE_REPLACED -> onPackageChanged(pkg)
        }
    }

    internal fun handleTimeBroadcast(action: String?) {
        when (action) {
            Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED -> onTimeChanged()
        }
    }

    fun registerAll() {
        if (!packageRegistered) {
            packageRegistered = tryRegister(packageChangeReceiver, createPackageFilter(), "PKG_RECEIVER_REGISTER_FAIL")
        }
        if (!timeRegistered) {
            timeRegistered = tryRegister(timeChangeReceiver, createTimeFilter(), "TIME_RECEIVER_REGISTER_FAIL")
        }
    }

    fun unregisterAll() {
        if (timeRegistered) {
            timeRegistered = false
            tryUnregister(timeChangeReceiver, "TIME_RECEIVER_UNREGISTER_FAIL")
        }
        if (packageRegistered) {
            packageRegistered = false
            tryUnregister(packageChangeReceiver, "PKG_RECEIVER_UNREGISTER_FAIL")
        }
    }

    private fun tryRegister(receiver: BroadcastReceiver, filter: IntentFilter, errorCode: String): Boolean {
        val failure = runCatching { registerReceiver(receiver, filter) }.exceptionOrNull() ?: return true
        if (failure is Error) throw failure
        if (failure is Exception) onFailure(errorCode, failure)
        return false
    }

    private fun tryUnregister(receiver: BroadcastReceiver, errorCode: String) {
        val failure = runCatching { unregisterReceiver(receiver) }.exceptionOrNull() ?: return
        if (failure is Error) throw failure
        if (failure is IllegalArgumentException) return
        if (failure is Exception) onFailure(errorCode, failure)
    }

    companion object {
        fun create(
            context: Context,
            onPackageChanged: (String) -> Unit,
            onTimeChanged: () -> Unit
        ): OverlaySystemReceiverRegistry = OverlaySystemReceiverRegistry(
            registerReceiver = { receiver, filter ->
                ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
            },
            unregisterReceiver = { receiver -> context.unregisterReceiver(receiver) },
            onPackageChanged = onPackageChanged,
            onTimeChanged = onTimeChanged
        )
    }
}
