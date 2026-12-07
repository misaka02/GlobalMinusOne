package com.example.globalminusone.ui.panel.cards

import android.content.Context
import com.example.globalminusone.browser.EmbeddedAppResolution
import com.example.globalminusone.browser.EmbeddedAppTargets
import com.example.globalminusone.data.AppLaunchMode
import com.example.globalminusone.data.ComponentItem
import com.example.globalminusone.data.ComponentType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.example.globalminusone.ui.panel.EmbeddedApplicationTarget

internal fun applicationCard(packageName: String, label: String, mode: AppLaunchMode) = ComponentItem(
    type = ComponentType.APP_ICON, title = label, packageName = packageName, appLaunchMode = mode)

/** Resolves a floating-capable launch target plus a human-readable rejection reason when unsupported. */
internal suspend fun resolveFloatingApplicationResult(
    context: Context,
    packageName: String,
    label: String
): Pair<EmbeddedApplicationTarget?, String?> = withContext(Dispatchers.IO) {
    val launch = runCatching { context.packageManager.getLaunchIntentForPackage(packageName)?.component }.getOrNull()
        ?: return@withContext null to "应用没有可启动的桌面入口"
    when (val resolution = EmbeddedAppTargets.resolveWithReason(context, launch)) {
        is EmbeddedAppResolution.Supported -> EmbeddedApplicationTarget(resolution.component, label) to null
        is EmbeddedAppResolution.Unsupported -> null to resolution.reason
    }
}

/** A floating-only card never falls back to a full-screen application on failure. */
internal suspend fun resolveFloatingApplication(context: Context, packageName: String, label: String): EmbeddedApplicationTarget? =
    resolveFloatingApplicationResult(context, packageName, label).first
