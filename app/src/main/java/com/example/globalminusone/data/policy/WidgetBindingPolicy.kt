package com.example.globalminusone.data.policy

import android.app.ActivityOptions
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.os.Build
import android.os.Bundle

/** Policy helpers for AppWidget binding, configuration, and picker visibility. */
object WidgetBindingPolicy {
    const val WIDGET_FEATURE_CONFIGURATION_OPTIONAL_FLAG = AppWidgetProviderInfo.WIDGET_FEATURE_CONFIGURATION_OPTIONAL
    const val WIDGET_FEATURE_HIDE_FROM_PICKER_FLAG = AppWidgetProviderInfo.WIDGET_FEATURE_HIDE_FROM_PICKER

    fun ownedIdForResult(allocatedId: Int?, returnedId: Int?): Int? =
        allocatedId?.takeIf { it > 0 && (returnedId == null || returnedId == it) }

    fun idsToRelease(ownedIds: Collection<Int>, savedIds: Set<Int>): Set<Int> =
        ownedIds.filterTo(mutableSetOf()) { it > 0 && it !in savedIds }

    fun canReconfigureWidget(widgetId: Int, hasConfigureComponent: Boolean): Boolean =
        widgetId > 0 && hasConfigureComponent

    fun idsToReleaseOnCancel(
        ownedIds: Collection<Int>,
        savedIds: Set<Int>,
        isReconfigureMode: Boolean
    ): Set<Int> = if (isReconfigureMode) emptySet() else idsToRelease(ownedIds, savedIds)

    fun shouldSkipInitialConfigure(
        sdkInt: Int,
        widgetFeatures: Int,
        hasConfigureComponent: Boolean
    ): Boolean {
        if (!hasConfigureComponent) return true
        return sdkInt >= Build.VERSION_CODES.S && (widgetFeatures and WIDGET_FEATURE_CONFIGURATION_OPTIONAL_FLAG) != 0
    }

    fun shouldHideFromWidgetPicker(sdkInt: Int, widgetFeatures: Int): Boolean =
        sdkInt >= Build.VERSION_CODES.P && (widgetFeatures and WIDGET_FEATURE_HIDE_FROM_PICKER_FLAG) != 0

    @Suppress("DEPRECATION")
    fun buildWidgetConfigureOptions(sdkInt: Int = Build.VERSION.SDK_INT): Bundle? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE || sdkInt < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            return null
        }
        val mode = if (Build.VERSION.SDK_INT >= 35 && sdkInt >= 35) {
            ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOW_ALWAYS
        } else {
            ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED
        }
        return ActivityOptions.makeBasic().setPendingIntentBackgroundActivityStartMode(mode).toBundle()
    }

    fun isVerifiedBoundProvider(
        expectedPackage: String?,
        expectedClass: String?,
        actualPackage: String?,
        actualClass: String?
    ): Boolean {
        if (actualPackage.isNullOrBlank() || actualClass.isNullOrBlank()) return false
        if (expectedPackage.isNullOrBlank() || expectedClass.isNullOrBlank()) return true
        return expectedPackage == actualPackage && expectedClass == actualClass
    }

    fun resolveVerifiedBoundProvider(
        appWidgetManager: AppWidgetManager,
        appWidgetId: Int,
        expected: AppWidgetProviderInfo?
    ): AppWidgetProviderInfo? {
        val live = try {
            appWidgetManager.getAppWidgetInfo(appWidgetId)
        } catch (_: Exception) {
            null
        } ?: return null
        val ok = isVerifiedBoundProvider(
            expectedPackage = expected?.provider?.packageName,
            expectedClass = expected?.provider?.className,
            actualPackage = live.provider?.packageName,
            actualClass = live.provider?.className
        )
        return if (ok) live else null
    }
}
