package com.example.globalminusone.service.overlay

import android.view.View
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner

/**
 * 悬浮窗专用的 Compose 生命周期、ViewModelStore 与 SavedState 宿主。
 * 每次迁移或重建窗口均绑定到全新 View 实例，由系统默认 WindowRecomposer 管理帧调度与销毁。
 * 状态迁移保持单调幂等，防止重复销毁或失败回滚期间触发非法 LifecycleRegistry 跃迁。
 */
class OverlayComposeLifecycleOwner internal constructor(
    unsafeMainThreadCheck: Boolean
) : LifecycleOwner, ViewModelStoreOwner, SavedStateRegistryOwner {

    constructor() : this(unsafeMainThreadCheck = false)

    private val lifecycleRegistry = if (unsafeMainThreadCheck) {
        LifecycleRegistry.createUnsafe(this)
    } else {
        LifecycleRegistry(this)
    }
    private val store = ViewModelStore()
    private val savedStateRegistryController = SavedStateRegistryController.create(this)
    private var savedStateRestored = false
    private var destroyed = false

    override val lifecycle: Lifecycle
        get() = lifecycleRegistry

    override val viewModelStore: ViewModelStore
        get() = store

    override val savedStateRegistry: SavedStateRegistry
        get() = savedStateRegistryController.savedStateRegistry

    val isDestroyed: Boolean
        get() = destroyed

    fun onCreate() {
        if (destroyed || lifecycleRegistry.currentState.isAtLeast(Lifecycle.State.CREATED)) return
        if (!savedStateRestored) {
            savedStateRestored = true
            runCatching { savedStateRegistryController.performAttach() }
            runCatching { savedStateRegistryController.performRestore(null) }
        }
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
    }

    fun onStart() {
        if (destroyed) return
        val state = lifecycleRegistry.currentState
        if (!state.isAtLeast(Lifecycle.State.CREATED) || state.isAtLeast(Lifecycle.State.STARTED)) return
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_START)
    }

    fun onResume() {
        if (destroyed) return
        val state = lifecycleRegistry.currentState
        if (!state.isAtLeast(Lifecycle.State.STARTED) || state.isAtLeast(Lifecycle.State.RESUMED)) return
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
    }

    fun onPause() {
        if (destroyed || !lifecycleRegistry.currentState.isAtLeast(Lifecycle.State.RESUMED)) return
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
    }

    fun onStop() {
        if (destroyed || !lifecycleRegistry.currentState.isAtLeast(Lifecycle.State.STARTED)) return
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_STOP)
    }

    fun onDestroy() {
        if (destroyed) return
        destroyed = true
        try {
            if (lifecycleRegistry.currentState.isAtLeast(Lifecycle.State.CREATED)) {
                lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
            }
        } finally {
            store.clear()
        }
    }

    fun attachToView(view: View) {
        view.setViewTreeLifecycleOwner(this)
        view.setViewTreeViewModelStoreOwner(this)
        view.setViewTreeSavedStateRegistryOwner(this)
    }
}
