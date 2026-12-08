package com.example.globalminusone

import android.app.Application
import android.content.ComponentCallbacks2
import android.content.Context
import android.content.Intent
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import com.example.globalminusone.data.backup.PanelBackupPageImportBridge
import com.example.globalminusone.data.customcard.CustomCardPanelImportBridge
import com.example.globalminusone.service.OverlayService
import com.example.globalminusone.service.GlobalAccessibilityService
import com.example.globalminusone.system.AppAndIntentLauncher
import com.example.globalminusone.system.SystemAccessibilityActions
import com.example.globalminusone.system.SystemAccessibilityActionsOwner
import com.example.globalminusone.system.ScreenToolRequests
import com.example.globalminusone.system.ScreenToolRequestsOwner
import com.example.globalminusone.system.PanelVisibilityRequests
import com.example.globalminusone.system.PanelVisibilityRequestsOwner
import com.example.globalminusone.system.trimCardImageCache
import com.example.globalminusone.ui.panel.cards.UserIconCache
import com.example.globalminusone.ui.panel.tools.trimTransferStashThumbCache
import androidx.compose.foundation.ComposeFoundationFlags
import androidx.compose.foundation.ExperimentalFoundationApi

internal enum class MemoryTrimAction { NONE, SOFT_TRIM, SEVERE_TRIM }

/**
 * Screen-off and backgrounding dispatch `TRIM_MEMORY_UI_HIDDEN` / `MODERATE`;
 * evicting overlay icon bitmaps there makes the first swipe after unlock jank.
 * Trim only under real memory pressure.
 */
internal fun resolveMemoryTrimAction(level: Int): MemoryTrimAction = when {
    level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL -> MemoryTrimAction.SOFT_TRIM
    level >= ComponentCallbacks2.TRIM_MEMORY_COMPLETE -> MemoryTrimAction.SEVERE_TRIM
    else -> MemoryTrimAction.NONE
}

class GlobalMinusOneApplication : Application(), PanelVisibilityRequestsOwner, SystemAccessibilityActionsOwner, ScreenToolRequestsOwner {
    override val panelVisibilityRequests: PanelVisibilityRequests = object : PanelVisibilityRequests {
        override fun open(context: Context) {
            OverlayService.start(context, OverlayService.ACTION_OPEN_PANEL)
        }

        override fun close(context: Context) {
            OverlayService.start(context, OverlayService.ACTION_CLOSE_PANEL)
        }
    }

    override fun currentSystemAccessibilityActions(): SystemAccessibilityActions? = GlobalAccessibilityService.instance

    override val screenToolRequests: ScreenToolRequests = object : ScreenToolRequests {
        override fun regionScreenshot(context: Context): Boolean =
            requestCapture(context, OverlayService.ACTION_REGION_SCREENSHOT)

        override fun screenAssistant(context: Context): Boolean =
            requestCapture(context, OverlayService.ACTION_SCREEN_ASSISTANT)

        private fun requestCapture(context: Context, action: String): Boolean =
            if (context is OverlayService) context.requestCapture(action) else OverlayService.start(context, action)

        override fun breenoTouch(context: Context) {
            OverlayService.start(context, OverlayService.ACTION_BREENO_TOUCH)
        }

        override fun supportsPrivilegedScreenCapture(context: Context): Boolean {
            val config = com.example.globalminusone.data.MinusOneRepository.getInstance(context).state.value.advancedConfig
            return config.rootModeEnabled || config.screenAssistantConfig.usePrivilegedCapture ||
                com.example.globalminusone.system.privilege.UserRootSession.authorizedEpoch() != null ||
                com.example.globalminusone.screenassistant.ScreenCaptureHub.shizukuAuthorized()
        }
    }

    @OptIn(ExperimentalFoundationApi::class)
    override fun onCreate() {
        super.onCreate()
        // Foundation 1.10.6 keeps a raw drag state across input streams. A lost
        // tracked pointer can leave that state waiting for an UP it cannot see.
        // Select the library's suspending detector before any Activity/overlay
        // creates nodes. Native scrolling, nested scroll and decay are unchanged.
        ComposeFoundationFlags.isNonSuspendingPointerInputInDraggableEnabled = false
        runCatching { com.example.globalminusone.data.diagnostics.AppRuntimeLogStore.initDiskPersistence(this) }
        runCatching { com.example.globalminusone.system.file.RootFileIo.initPersistence(this) }
        com.example.globalminusone.data.customcard.CustomCardStoreRegistry.onCardsMutatedHook = {
            com.example.globalminusone.data.backup.WebDavAutoSyncCoordinator.onExternalDataCommitted(this)
        }
        com.example.globalminusone.data.customcard.CustomCardStoreRegistry.onCardStorageMutatedHook = {
            com.example.globalminusone.data.backup.WebDavAutoSyncCoordinator.onExternalDataCommitted(
                context = this,
                debounceMs = com.example.globalminusone.data.backup.WebDavAutoSyncCoordinator.STORAGE_DEBOUNCE_MS,
                replacePending = false
            )
        }
        runCatching { com.example.globalminusone.data.backup.WebDavAutoSyncCoordinator.reconcilePendingOnStartup(this) }
        // No WebView initialization when no private profile is registered. A previous
        // crash is cleaned at the process entry shared by activities and services.
        runCatching { com.example.globalminusone.browser.PrivateWebProfile.cleanupStaleOnStartup(this) }
        runCatching { com.example.globalminusone.ui.panel.tools.initGlobalCountdownTimerRuntime(this) }
        publishDynamicShortcuts()
    }

    private fun publishDynamicShortcuts() {
        runCatching {
            val icon = IconCompat.createWithResource(this, R.mipmap.ic_launcher)
            val mainIntent = Intent(this, MainActivity::class.java)
                .setAction(Intent.ACTION_VIEW)
                .putExtra("force_settings", true)
                .putExtra("open_screen", "MAIN")
            val ocrIntent = Intent(this, MainActivity::class.java)
                .setAction(Intent.ACTION_VIEW)
                .putExtra("force_settings", true)
                .putExtra("open_screen", "SCREEN_ASSISTANT")
            ShortcutManagerCompat.setDynamicShortcuts(
                this,
                listOf(
                    ShortcutInfoCompat.Builder(this, "open_main_settings")
                        .setShortLabel(getString(R.string.shortcut_settings_short))
                        .setLongLabel(getString(R.string.shortcut_settings_long))
                        .setIcon(icon)
                        .setIntent(mainIntent)
                        .build(),
                    ShortcutInfoCompat.Builder(this, "open_ocr_settings")
                        .setShortLabel(getString(R.string.shortcut_ocr_short))
                        .setLongLabel(getString(R.string.shortcut_ocr_long))
                        .setIcon(icon)
                        .setIntent(ocrIntent)
                        .build()
                )
            )
        }
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        when (resolveMemoryTrimAction(level)) {
            MemoryTrimAction.NONE -> Unit
            MemoryTrimAction.SOFT_TRIM -> trimCachedMemory(severe = false)
            MemoryTrimAction.SEVERE_TRIM -> trimCachedMemory(severe = true)
        }
    }

    override fun onLowMemory() {
        super.onLowMemory()
        trimCachedMemory(severe = true)
    }

    private fun trimCachedMemory(severe: Boolean) {
        trimCardImageCache(clearAll = severe)
        UserIconCache.trimMemory(clearAll = severe)
        AppAndIntentLauncher.trimMemoryCaches(severe = severe)
        trimTransferStashThumbCache(clearAll = severe)
        com.example.globalminusone.ui.panel.keyboard.KeyboardSharedAppIndexCache.clear()
        if (severe) {
            PanelBackupPageImportBridge.clear()
            CustomCardPanelImportBridge.clear()
            com.example.globalminusone.system.ai.ScreenCaptureAiBridge.clearAll()
            com.example.globalminusone.system.agent.SelfAgentOrchestrator.trimMemoryCaches()
        }
    }
}
