package com.example.globalminusone.data.storage

import android.content.Context
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import com.example.globalminusone.core.async.runCatchingCancellable
import com.example.globalminusone.data.diagnostics.AppRuntimeLogStore
import com.example.globalminusone.data.diagnostics.RuntimeLogCategory
import com.example.globalminusone.data.style.GmoAccentPreset
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/**
 * Reactive single-source persistence store for app-wide UI chrome appearance preferences
 * (currently the muted [GmoAccentPreset] choice), backed by [AppPrefs.UI_APPEARANCE].
 *
 * Uses a strongly-referenced [SharedPreferences.OnSharedPreferenceChangeListener] so companion
 * backup restores automatically update all live Compose trees without coupling `data/storage/`
 * to `data/backup/`.
 *
 * Exposes [preloadAsync] and [awaitLoaded] so [com.example.globalminusone.GlobalMinusOneApplication]
 * and Compose theme roots coalesce onto a single idempotent IO load without main-thread lock
 * contention or duplicate reads.
 */
object UiAppearanceStore {
    const val KEY_ACCENT_PRESET: String = "accent_preset"

    // Lock ordering: always acquire ioLock before stateLock (never the reverse).
    // stateLock guards only in-memory references and is never held across disk I/O,
    // so preloadAsync/awaitLoaded can coalesce without blocking on SharedPreferences reads.
    private val ioLock = Any()
    private val stateLock = Any()
    private val _accentPreset = MutableStateFlow(GmoAccentPreset.DEFAULT)
    val accentPreset: StateFlow<GmoAccentPreset> = _accentPreset.asStateFlow()

    private val _loaded = MutableStateFlow(false)
    val loaded: StateFlow<Boolean> = _loaded.asStateFlow()

    @Volatile
    private var attachedPrefs: SharedPreferences? = null

    @Volatile
    private var inFlightLoad: CompletableDeferred<GmoAccentPreset>? = null

    private val prefsListener = SharedPreferences.OnSharedPreferenceChangeListener { sp, key ->
        if (key == null || key == KEY_ACCENT_PRESET) {
            _accentPreset.value = GmoAccentPreset.fromStorageKey(sp.getString(KEY_ACCENT_PRESET, null))
        }
    }

    fun currentAccentPreset(): GmoAccentPreset = _accentPreset.value

    fun preloadAsync(context: Context, scope: CoroutineScope): Deferred<GmoAccentPreset> {
        if (attachedPrefs != null) return CompletableDeferred(_accentPreset.value)
        inFlightLoad?.takeIf { it.isActive }?.let { return it }
        val appCtx = context.applicationContext ?: context
        val toStart: CompletableDeferred<GmoAccentPreset> = synchronized(stateLock) {
            if (attachedPrefs != null) return CompletableDeferred(_accentPreset.value)
            inFlightLoad?.takeIf { it.isActive }?.let { return it }
            CompletableDeferred<GmoAccentPreset>().also { inFlightLoad = it }
        }
        scope.launch(Dispatchers.IO) {
            var completed = false
            try {
                val result = runCatchingCancellable { ensureLoaded(appCtx) }
                result.onSuccess { preset ->
                    completed = true
                    toStart.complete(preset)
                }.onFailure { err ->
                    AppRuntimeLogStore.warn(
                        RuntimeLogCategory.STORAGE,
                        "UI_APPEARANCE_PRELOAD_FAIL",
                        "${err.javaClass.simpleName}: ${err.message.orEmpty().take(120)}"
                    )
                    completed = true
                    toStart.complete(_accentPreset.value)
                }
            } finally {
                synchronized(stateLock) {
                    if (inFlightLoad === toStart) inFlightLoad = null
                }
                if (!completed) toStart.cancel()
            }
        }
        return toStart
    }

    suspend fun awaitLoaded(context: Context): GmoAccentPreset {
        if (attachedPrefs != null) return _accentPreset.value
        val pending = synchronized(stateLock) { inFlightLoad?.takeIf { !it.isCancelled } }
        if (pending != null) return pending.await()
        return withContext(Dispatchers.IO) { ensureLoaded(context) }
    }

    fun ensureLoaded(context: Context): GmoAccentPreset {
        if (attachedPrefs != null) return _accentPreset.value
        return synchronized(ioLock) {
            if (attachedPrefs == null) {
                runCatchingCancellable {
                    val sp = AppPrefs.open(context, AppPrefs.UI_APPEARANCE)
                    val resolved = GmoAccentPreset.fromStorageKey(sp.getString(KEY_ACCENT_PRESET, null))
                    sp.registerOnSharedPreferenceChangeListener(prefsListener)
                    synchronized(stateLock) {
                        _accentPreset.value = resolved
                        attachedPrefs = sp
                        _loaded.value = true
                        inFlightLoad?.complete(resolved)
                        inFlightLoad = null
                    }
                }.onFailure { err ->
                    AppRuntimeLogStore.warn(
                        RuntimeLogCategory.STORAGE,
                        "UI_APPEARANCE_LOAD_FAIL",
                        "${err.javaClass.simpleName}: ${err.message.orEmpty().take(120)}"
                    )
                }
            }
            _accentPreset.value
        }
    }

    fun readAccentPreset(context: Context): GmoAccentPreset = synchronized(ioLock) {
        val resolved = runCatchingCancellable {
            val sp = attachedPrefs ?: AppPrefs.open(context, AppPrefs.UI_APPEARANCE)
            GmoAccentPreset.fromStorageKey(sp.getString(KEY_ACCENT_PRESET, null))
        }.getOrDefault(GmoAccentPreset.DEFAULT)
        _accentPreset.value = resolved
        resolved
    }

    private val persistExecutor = ThreadPoolExecutor(1, 1, 30L, TimeUnit.SECONDS, LinkedBlockingQueue()) { r ->
        Thread(r, "gmo-ui-appearance-io").apply { isDaemon = true }
    }.apply { allowCoreThreadTimeOut(true) }

    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }

    /**
     * Persists [preset] on a dedicated single-threaded IO executor in strict FIFO order without
     * blocking the Main thread on `SharedPreferences.Editor.commit()` or [ioLock].
     */
    fun enqueueAccentPreset(
        context: Context,
        preset: GmoAccentPreset,
        onDoneMain: (Boolean) -> Unit = {}
    ) {
        val appCtx = context.applicationContext ?: context
        persistExecutor.execute {
            val saved = setAccentPreset(appCtx, preset)
            mainHandler.post { onDoneMain(saved) }
        }
    }

    suspend fun setAccentPresetAsync(
        context: Context,
        preset: GmoAccentPreset,
        ioDispatcher: CoroutineDispatcher = Dispatchers.IO
    ): Boolean = withContext(ioDispatcher) {
        setAccentPreset(context.applicationContext ?: context, preset)
    }

    fun setAccentPreset(context: Context, preset: GmoAccentPreset): Boolean = synchronized(ioLock) {
        var openedPrefs: SharedPreferences? = null
        val saved = runCatchingCancellable {
            val sp = attachedPrefs ?: AppPrefs.open(context, AppPrefs.UI_APPEARANCE).also { openedPrefs = it }
            val ok = sp.edit().putString(KEY_ACCENT_PRESET, preset.storageKey).commit()
            if (ok && openedPrefs != null) {
                sp.registerOnSharedPreferenceChangeListener(prefsListener)
            }
            ok
        }.onFailure { err ->
            AppRuntimeLogStore.warn(
                RuntimeLogCategory.STORAGE,
                "UI_APPEARANCE_SAVE_FAIL",
                "${err.javaClass.simpleName}: ${err.message.orEmpty().take(120)}"
            )
        }.getOrDefault(false)
        if (saved) {
            synchronized(stateLock) {
                if (attachedPrefs == null && openedPrefs != null) {
                    attachedPrefs = openedPrefs
                    _loaded.value = true
                }
                _accentPreset.value = preset
                inFlightLoad?.complete(preset)
                inFlightLoad = null
            }
        }
        saved
    }

    internal fun resetForTest(preset: GmoAccentPreset = GmoAccentPreset.DEFAULT) {
        synchronized(ioLock) {
            val prevPrefs = synchronized(stateLock) {
                val prev = attachedPrefs
                attachedPrefs = null
                inFlightLoad?.cancel()
                inFlightLoad = null
                _loaded.value = false
                _accentPreset.value = preset
                prev
            }
            prevPrefs?.unregisterOnSharedPreferenceChangeListener(prefsListener)
        }
    }
}
