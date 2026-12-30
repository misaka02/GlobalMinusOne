package com.example.globalminusone

import android.app.Application
import android.content.ComponentCallbacks2
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import com.example.globalminusone.core.async.runCatchingCancellable
import com.example.globalminusone.core.ports.ActivityEntryRequests
import com.example.globalminusone.core.ports.ActivityEntryRequestsOwner
import com.example.globalminusone.data.backup.PanelBackupPageImportBridge
import com.example.globalminusone.data.customcard.CustomCardPanelImportBridge
import com.example.globalminusone.data.diagnostics.AppRuntimeLogStore
import com.example.globalminusone.data.diagnostics.RuntimeLogCategory
import com.example.globalminusone.service.OverlayService
import com.example.globalminusone.service.GlobalAccessibilityService
import com.example.globalminusone.service.overlay.OverlayHostBridge
import com.example.globalminusone.service.overlay.OverlayHostBridgeOwner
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
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

private const val APP_STARTUP_LOG_TAG = "GmoAppStartup"

/**
 * Runs a non-fatal startup task while logging [Exception] failures to [AppRuntimeLogStore]
 * without ever swallowing JVM [Error]s (e.g. `OutOfMemoryError`, `LinkageError`).
 */
internal inline fun runStartupTaskSafely(
    taskName: String,
    logFailure: (String, Exception) -> Unit = { name, ex ->
        val detail = "$name: ${ex.javaClass.simpleName}: ${ex.message.orEmpty().take(120)}"
        runCatchingCancellable {
            AppRuntimeLogStore.warn(RuntimeLogCategory.STORAGE, "APP_STARTUP_TASK_FAIL", detail)
        }.onFailure {
            Log.w(APP_STARTUP_LOG_TAG, detail, ex)
        }
    },
    block: () -> Unit
): Boolean {
    val result = runCatchingCancellable(block)
    val failure = result.exceptionOrNull() as? Exception ?: return result.isSuccess
    logFailure(taskName, failure)
    return false
}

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

class GlobalMinusOneApplication :
    Application(),
    PanelVisibilityRequestsOwner,
    SystemAccessibilityActionsOwner,
    ScreenToolRequestsOwner,
    OverlayHostBridgeOwner,
    ActivityEntryRequestsOwner {

    private val hostBridge by lazy(LazyThreadSafetyMode.SYNCHRONIZED) { AppOverlayHostBridge(this) }
    private val startupScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val startupReadyDeferred = CompletableDeferred<Unit>()
    val startupReady: Deferred<Unit> get() = startupReadyDeferred

    override val overlayHostBridge: OverlayHostBridge get() = hostBridge

    override val activityEntryRequests: ActivityEntryRequests get() = hostBridge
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
        // Install crash hook early; initDiskPersistence dispatches its disk load onto its own IO scope.
        runStartupTaskSafely("runtime_log_init") { AppRuntimeLogStore.initDiskPersistence(this) }
        com.example.globalminusone.data.MinusOneRepository.onStatePersistedGlobalHook = { ctx ->
            com.example.globalminusone.data.backup.WebDavAutoSyncCoordinator.onRepositoryStateCommitted(ctx)
        }
        com.example.globalminusone.data.MinusOneRepository.onPanelEditFinishedGlobalHook = { ctx ->
            com.example.globalminusone.data.backup.WebDavAutoSyncCoordinator.reconcilePendingOnStartup(ctx)
        }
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
        runStartupTaskSafely("countdown_timer_init") {
            com.example.globalminusone.ui.panel.tools.initGlobalCountdownTimerRuntime(this)
        }
        // Launch tiny UI appearance preload in its own idempotent IO deferred so Theme.kt can await
        // it immediately without lock contention or head-of-line blocking behind heavier startup IO.
        val appearancePreload = com.example.globalminusone.data.storage.UiAppearanceStore.preloadAsync(
            context = this,
            scope = startupScope
        )
        // Offload remaining disk & IPC startup tasks off the main thread and signal readiness on completion.
        startupScope.launch {
            try {
                runStartupTaskSafely("root_file_io_init") {
                    com.example.globalminusone.system.file.RootFileIo.initPersistence(this@GlobalMinusOneApplication)
                }
                runStartupTaskSafely("webdav_reconcile_startup") {
                    com.example.globalminusone.data.backup.WebDavAutoSyncCoordinator.reconcilePendingOnStartup(
                        this@GlobalMinusOneApplication
                    )
                }
                publishDynamicShortcuts()
                runStartupTaskSafely("ui_appearance_load") {
                    appearancePreload.await()
                }
            } finally {
                startupReadyDeferred.complete(Unit)
            }
        }
        // No WebView initialization when no private profile is registered; defer to main looper
        // after onCreate returns because PrivateWebProfile requires @UiThread.
        Handler(Looper.getMainLooper()).post {
            runStartupTaskSafely("private_web_profile_cleanup") {
                com.example.globalminusone.browser.PrivateWebProfile.cleanupStaleOnStartup(this)
            }
        }
    }

    private fun publishDynamicShortcuts() {
        runStartupTaskSafely("publish_dynamic_shortcuts") {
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
        com.example.globalminusone.system.customcard.CustomCardImageLoader.trimMemory(clearAll = severe)
        com.example.globalminusone.ui.panel.keyboard.KeyboardSharedAppIndexCache.clear()
        if (severe) {
            com.example.globalminusone.ui.panel.cards.clearIndexedDrawerMemoryCache()
            PanelBackupPageImportBridge.clear()
            CustomCardPanelImportBridge.clear()
            com.example.globalminusone.system.ai.ScreenCaptureAiBridge.clearAll()
            com.example.globalminusone.system.agent.SelfAgentOrchestrator.trimMemoryCaches()
        }
    }
}
