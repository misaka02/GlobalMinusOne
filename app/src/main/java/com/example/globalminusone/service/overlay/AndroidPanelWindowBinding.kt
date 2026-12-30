package com.example.globalminusone.service.overlay

import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.compose.ui.platform.ComposeView
import com.example.globalminusone.core.async.runCatchingCancellable
import com.example.globalminusone.core.ports.OverlayMountHandle
import com.example.globalminusone.data.diagnostics.AppRuntimeLogStore
import com.example.globalminusone.data.diagnostics.RuntimeLogCategory

internal class PanelWindowInstance(
    val root: FrameLayout,
    val composeView: ComposeView,
    val lifecycleOwner: OverlayComposeLifecycleOwner,
    val params: WindowManager.LayoutParams,
    val mountHandle: OverlayMountHandle
)

internal fun interface PanelWindowFactory {
    fun create(
        targetType: Int,
        targetManager: WindowManager,
        freshParams: WindowManager.LayoutParams
    ): PanelWindowInstance
}

/**
 * Owns the active Compose panel window instance and rebuilds a clean View + LayoutParams(token=null)
 * + LifecycleOwner whenever the window layer (`TYPE_APPLICATION_OVERLAY` <-> `TYPE_ACCESSIBILITY_OVERLAY`)
 * or owning `WindowManager` changes.
 */
internal class AndroidPanelWindowBinding : PanelWindowBackend<FrameLayout, WindowManager> {
    override lateinit var defaultManager: WindowManager
        private set
    override lateinit var manager: WindowManager
        private set
    private lateinit var templateParams: WindowManager.LayoutParams
    private var factory: PanelWindowFactory? = null
    private var instance: PanelWindowInstance? = null
    private var preservedVisibleForFallback = false

    val hasView: Boolean get() = instance != null
    val hasParams: Boolean get() = instance != null || ::templateParams.isInitialized
    override val view: FrameLayout get() = checkNotNull(instance).root
    val params: WindowManager.LayoutParams get() = instance?.params ?: templateParams
    override val type: Int get() = params.type

    fun configure(
        defaultManager: WindowManager,
        initialParams: WindowManager.LayoutParams,
        factory: PanelWindowFactory
    ) {
        this.defaultManager = defaultManager
        if (!::manager.isInitialized) this.manager = defaultManager
        this.templateParams = initialParams
        this.factory = factory
    }

    override fun prepareForAttach(targetType: Int, targetManager: WindowManager) {
        val current = instance
        val snapshotParams = current?.params ?: templateParams
        val wasVisible = current?.let { it.root.visibility == View.VISIBLE } ?: preservedVisibleForFallback
        preservedVisibleForFallback = false
        if (current != null) {
            instance = null
            disposeInstance(current)
        }
        val freshParams = cloneLayoutParamsForFreshAttach(snapshotParams, targetType)
        val created = checkNotNull(factory) { "PanelWindowFactory not configured" }
            .create(targetType, targetManager, freshParams)
        created.root.visibility = if (wasVisible) View.VISIBLE else View.GONE
        instance = created
        manager = targetManager
        templateParams = created.params
    }

    override fun update(view: FrameLayout) = manager.updateViewLayout(view, params)
    override fun removeImmediate(view: FrameLayout) = manager.removeViewImmediate(view)
    override fun add(view: FrameLayout) = manager.addView(view, params)

    override fun rollbackFailedAttach() = rollbackFailedAttach(preserveVisibilityForFallback = false)

    override fun rollbackFailedAttach(preserveVisibilityForFallback: Boolean) {
        val current = instance
        preservedVisibleForFallback = preserveVisibilityForFallback &&
            (current?.root?.visibility == View.VISIBLE || preservedVisibleForFallback)
        if (current == null) return
        instance = null
        disposeInstance(current)
    }

    fun updateLayout() {
        val current = instance ?: return
        manager.updateViewLayout(current.root, current.params)
    }

    override fun destroy() {
        preservedVisibleForFallback = false
        val current = instance ?: return
        instance = null
        try {
            val removeErr = removePanelWindowView(
                removeImmediate = { manager.removeViewImmediate(current.root) },
                removeFallback = { manager.removeView(current.root) }
            )
            if (removeErr != null && removeErr !is IllegalArgumentException) {
                AppRuntimeLogStore.warn(
                    RuntimeLogCategory.OVERLAY,
                    "PANEL_REMOVE_FAIL",
                    "${removeErr.javaClass.simpleName}: ${removeErr.message.orEmpty().take(120)}"
                )
            }
        } finally {
            disposeInstance(current)
        }
    }

    private fun disposeInstance(target: PanelWindowInstance) {
        runPanelWindowDisposalSteps(
            steps = listOf(
                "mountHandle.dispose" to { target.mountHandle.dispose() },
                "composeView.disposeComposition" to { target.composeView.disposeComposition() },
                "lifecycle.onPause" to { target.lifecycleOwner.onPause() },
                "lifecycle.onStop" to { target.lifecycleOwner.onStop() },
                "lifecycle.onDestroy" to { target.lifecycleOwner.onDestroy() }
            )
        )
    }
}

/**
 * Executes ordered window disposal steps without skipping remaining teardown on failure.
 * Non-fatal exceptions are reported via [onStepFailure]; fatal [Error]s are rethrown after
 * every remaining step has been attempted so lifecycle/Compose/ViewModelStore resources never leak.
 */
internal fun runPanelWindowDisposalSteps(
    steps: List<Pair<String, () -> Unit>>,
    onStepFailure: (step: String, failure: Exception) -> Unit = { step, failure ->
        AppRuntimeLogStore.warn(
            RuntimeLogCategory.OVERLAY,
            "PANEL_DISPOSE_STEP_FAIL",
            "step=$step ${failure.javaClass.simpleName}: ${failure.message.orEmpty().take(120)}"
        )
    }
) {
    var fatalError: Error? = null
    for ((step, action) in steps) {
        val failure = runCatching(action).exceptionOrNull() ?: continue
        when (failure) {
            is Error -> if (fatalError == null) fatalError = failure else fatalError.addSuppressed(failure)
            is Exception -> onStepFailure(step, failure)
            else -> throw failure
        }
    }
    if (fatalError != null) throw fatalError
}

/**
 * Attempts immediate view removal and falls back to deferred removal only for non-fatal [Exception]s.
 * Fatal [Error]s from either path are rethrown immediately without being masked by recovery.
 */
internal fun removePanelWindowView(
    removeImmediate: () -> Unit,
    removeFallback: () -> Unit
): Throwable? {
    val first = runCatchingCancellable(removeImmediate)
    if (first.isSuccess) return null
    val second = runCatchingCancellable(removeFallback)
    if (second.isSuccess) return null
    return second.exceptionOrNull()
}
