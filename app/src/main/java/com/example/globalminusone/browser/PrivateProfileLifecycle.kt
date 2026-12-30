package com.example.globalminusone.browser

/** Identity-based lifecycle gate; deletion runs at most once and only after the bound view is destroyed. */
internal class PrivateProfileLifecycle<T : Any> {
    private var bound: T? = null
    private var closing = false
    private var deleted = false

    fun bind(view: T) {
        check(!closing && !deleted && bound == null)
        bound = view
    }

    /** Null means deletion is deferred until the bound view has been destroyed, or already ran. */
    fun finishIfUnbound(delete: () -> Boolean): Boolean? {
        closing = true
        if (deleted || bound != null) return null
        deleted = true
        return delete()
    }

    /** Called strictly after destroy(); an unrelated view cannot release the private profile. */
    fun onViewDestroyed(view: T, delete: () -> Boolean): Boolean? {
        if (deleted || bound !== view) return null
        bound = null
        closing = true
        deleted = true
        return delete()
    }
}
