package com.example.globalminusone.browser

import android.content.Context
import android.webkit.WebView
import androidx.annotation.UiThread
import androidx.webkit.ProfileStore
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.example.globalminusone.core.async.runCatchingCancellable
import com.example.globalminusone.data.diagnostics.AppRuntimeLogStore
import com.example.globalminusone.data.diagnostics.RuntimeLogCategory
import com.example.globalminusone.data.storage.AppPrefs
import java.util.UUID
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/** UI-thread only. A private WebView must be destroyed before its profile is deleted. */
internal class PrivateWebProfile(context: Context) {
    private val appContext = context.applicationContext
    private var lifecycle = PrivateProfileLifecycle<WebView>()
    var activeName: String? = null
        private set

    fun supported(): Boolean = runCatchingCancellable {
        WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)
    }.getOrDefault(false)

    @UiThread fun start(): Boolean {
        if (activeName != null || !cleanupStaleOnStartup(appContext)) return false
        if (!supported()) return false
        val name = PREFIX + UUID.randomUUID().toString()
        // Register in memory and enqueue durable off-UI commit before profile creation so a crash remains recoverable
        // without blocking the UI thread on synchronous SharedPreferences.Editor.commit().
        addPending(appContext, name)
        return runCatchingCancellable {
            ProfileStore.getInstance().getOrCreateProfile(name)
            lifecycle = PrivateProfileLifecycle()
            activeNames.add(name)
            activeName = name
            true
        }.getOrElse { failure ->
            AppRuntimeLogStore.warn(
                RuntimeLogCategory.BROWSER,
                "PRIVATE_PROFILE_START_FAIL",
                "${failure.javaClass.simpleName}: ${failure.message.orEmpty().take(120)}"
            )
            false
        }
    }

    @UiThread fun bind(view: WebView) {
        WebViewCompat.setProfile(view, checkNotNull(activeName))
        lifecycle.bind(view)
    }

    @UiThread fun applyThirdPartyCookiePolicy(view: WebView) {
        val manager = runCatchingCancellable {
            activeName?.let { ProfileStore.getInstance().getProfile(it)?.cookieManager }
        }.getOrNull() ?: android.webkit.CookieManager.getInstance()
        manager.setAcceptThirdPartyCookies(view, false)
    }

    /** Null means a bound WebView still needs to be destroyed. */
    @UiThread fun finishIfUnbound(): Boolean? = if (activeName == null) null else
        lifecycle.finishIfUnbound(::deleteActive)

    /** Must be called after view.destroy(). Other WebViews cannot release this profile. */
    @UiThread fun onViewDestroyed(view: WebView): Boolean? = if (activeName == null) null else
        lifecycle.onViewDestroyed(view, ::deleteActive)

    /** Returns true only after the provider confirms deletion. Never touches the default profile. */
    private fun deleteActive(): Boolean {
        val name = activeName ?: return false
        val deleted = runCatchingCancellable {
            supported() && (ProfileStore.getInstance().getProfile(name) == null ||
                ProfileStore.getInstance().deleteProfile(name))
        }.getOrElse { failure ->
            AppRuntimeLogStore.warn(
                RuntimeLogCategory.BROWSER,
                "PRIVATE_PROFILE_DELETE_FAIL",
                "${failure.javaClass.simpleName}: ${failure.message.orEmpty().take(120)}"
            )
            false
        }
        activeNames.remove(name)
        activeName = null
        if (deleted) removePending(appContext, name)
        return deleted
    }

    companion object {
        private const val KEY_PENDING = "pending_profile_names"
        private const val PREFIX = "globalminusone_ephemeral_"
        private val activeNames = mutableSetOf<String>()
        private val pendingLock = Any()
        private var pendingCache: MutableSet<String>? = null
        private val persistExecutor = ThreadPoolExecutor(1, 1, 30L, TimeUnit.SECONDS, LinkedBlockingQueue()) { r ->
            Thread(r, "gmo-private-web-profile-io").apply { isDaemon = true }
        }.apply { allowCoreThreadTimeOut(true) }

        @UiThread fun configureThirdPartyCookies(view: WebView, profile: PrivateWebProfile, privateMode: Boolean) {
            if (privateMode) profile.applyThirdPartyCookiePolicy(view)
            else android.webkit.CookieManager.getInstance().setAcceptThirdPartyCookies(view, false)
        }

        internal fun pendingNames(context: Context): Set<String> = synchronized(pendingLock) {
            val cached = pendingCache
            if (cached != null) return@synchronized cached.toSet()
            val loaded = AppPrefs.open(context, AppPrefs.PRIVATE_WEB_PROFILES)
                .getStringSet(KEY_PENDING, emptySet()).orEmpty()
                .filterTo(mutableSetOf()) { it.startsWith(PREFIX) }
            pendingCache = loaded
            loaded.toSet()
        }

        internal fun addPending(context: Context, name: String) {
            val appCtx = context.applicationContext ?: context
            val snapshot = synchronized(pendingLock) {
                val set = pendingCache ?: AppPrefs.open(appCtx, AppPrefs.PRIVATE_WEB_PROFILES)
                    .getStringSet(KEY_PENDING, emptySet()).orEmpty()
                    .filterTo(mutableSetOf()) { it.startsWith(PREFIX) }
                    .also { pendingCache = it }
                set.add(name)
                set.toSet()
            }
            enqueuePersistPending(appCtx, snapshot)
        }

        internal fun removePending(context: Context, name: String) {
            val appCtx = context.applicationContext ?: context
            val snapshot = synchronized(pendingLock) {
                val set = pendingCache ?: AppPrefs.open(appCtx, AppPrefs.PRIVATE_WEB_PROFILES)
                    .getStringSet(KEY_PENDING, emptySet()).orEmpty()
                    .filterTo(mutableSetOf()) { it.startsWith(PREFIX) }
                    .also { pendingCache = it }
                set.remove(name)
                set.toSet()
            }
            enqueuePersistPending(appCtx, snapshot)
        }

        private fun enqueuePersistPending(appCtx: Context, snapshot: Set<String>) {
            persistExecutor.execute {
                val ok = runCatchingCancellable {
                    AppPrefs.open(appCtx, AppPrefs.PRIVATE_WEB_PROFILES)
                        .edit().putStringSet(KEY_PENDING, snapshot).commit()
                }.getOrDefault(false)
                if (!ok) {
                    AppRuntimeLogStore.warn(
                        RuntimeLogCategory.BROWSER,
                        "PRIVATE_PROFILE_PERSIST_FAIL",
                        "无痕浏览器 Profile 待清理名单后台写盘失败"
                    )
                }
            }
        }

        internal fun awaitPendingPersistenceForTest() {
            persistExecutor.submit {}.get(5, TimeUnit.SECONDS)
        }

        internal fun resetCacheForTest() = synchronized(pendingLock) {
            pendingCache = null
            activeNames.clear()
        }

        /** Reads only a small preference when there is no private-profile residue. */
        @UiThread fun cleanupStaleOnStartup(context: Context): Boolean {
            val pending = pendingNames(context)
            if (pending.isEmpty()) return true
            if (!runCatchingCancellable { WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE) }.getOrDefault(false)) return false
            val store = runCatchingCancellable { ProfileStore.getInstance() }.getOrNull() ?: return false
            for (name in pending) {
                if (name in activeNames) continue
                val deleted = runCatchingCancellable { store.getProfile(name) == null || store.deleteProfile(name) }
                    .getOrDefault(false)
                if (deleted) removePending(context, name)
            }
            return pendingNames(context).all { it in activeNames }
        }
    }
}
