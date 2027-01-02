package com.example.globalminusone.ui.panel.file

import androidx.compose.runtime.mutableStateOf
import com.example.globalminusone.core.async.runCatchingCancellable
import com.example.globalminusone.data.diagnostics.AppRuntimeLogStore
import com.example.globalminusone.data.diagnostics.RuntimeLogCategory
import com.example.globalminusone.system.file.BrowserEntry
import com.example.globalminusone.system.file.BrowserLocation
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.ensureActive
import java.util.concurrent.atomic.AtomicLong

/** Cache/grant checks and asynchronous publication for one pane. Observation remains lifecycle-owned. */
internal class FileBrowserDirectoryState(
    private val ioDispatcher: CoroutineDispatcher? = null,
    private val computeDispatcher: CoroutineDispatcher? = null
) {
    val entries = mutableStateOf<List<BrowserEntry>>(emptyList())
    val visibleEntries = mutableStateOf<List<BrowserEntry>>(emptyList())
    val locationKey = mutableStateOf<String?>(null)
    val loading = mutableStateOf(false)
    val error = mutableStateOf<String?>(null)
    private val requests = AtomicLong()

    @Synchronized fun invalidate(): Long = requests.incrementAndGet()

    private suspend fun <T> runOnIo(block: suspend () -> T): T =
        if (ioDispatcher != null) withContext(ioDispatcher) { block() } else block()

    private suspend fun <T> runOnCompute(block: suspend () -> T): T =
        if (computeDispatcher != null) withContext(computeDispatcher) { block() } else block()

    /** Only short state assignments run under this monitor; filtering/IO stay outside it. */
    @Synchronized
    private fun publish(request: Long, update: () -> Unit): Boolean {
        if (requests.get() != request) return false
        update()
        return true
    }

    suspend fun load(
        current: BrowserLocation?,
        cached: suspend (BrowserLocation) -> List<BrowserEntry>?,
        fresh: (BrowserLocation) -> Boolean,
        list: suspend (BrowserLocation) -> List<BrowserEntry>,
        invalidateCache: (BrowserLocation) -> Unit,
        filterCached: (List<BrowserEntry>) -> List<BrowserEntry>
    ) {
        val caller = currentCoroutineContext()
        val request = synchronized(this) { caller.ensureActive(); requests.incrementAndGet() }
        publish(request) { error.value = null }
        if (current == null) {
            publish(request) {
                entries.value = emptyList()
                visibleEntries.value = emptyList()
                locationKey.value = null
                loading.value = false
            }
            return
        }
        try {
            // cached() validates access first. Never expose cached rows before this succeeds.
            val snapshot = runOnIo { cached(current) }
            caller.ensureActive()
            val retained = synchronized(this) {
                if (requests.get() != request) return
                snapshot ?: entries.value.takeIf { locationKey.value == current.key }.orEmpty()
            }
            val cachedVisible = runOnCompute { filterCached(retained) }
            caller.ensureActive()
            if (!publish(request) {
                entries.value = retained
                visibleEntries.value = cachedVisible
                locationKey.value = current.key
                loading.value = snapshot == null
            }) return
            if (snapshot != null && runOnIo { fresh(current) }) return
            val loaded = runOnIo { list(current) }
            val filtered = runOnCompute { filterCached(loaded) }
            caller.ensureActive()
            publish(request) {
                entries.value = loaded
                visibleEntries.value = filtered
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            runCatchingCancellable { runOnIo { invalidateCache(current) } }.onFailure { err ->
                AppRuntimeLogStore.warn(
                    RuntimeLogCategory.FILE,
                    "DIR_CACHE_INVALIDATE_FAIL",
                    "${current.title}: ${err.javaClass.simpleName}: ${err.message.orEmpty().take(80)}"
                )
            }
            publish(request) {
                entries.value = emptyList()
                visibleEntries.value = emptyList()
                error.value = e.message ?: "目录加载失败，请重试"
            }
        } finally {
            if (caller.isActive) publish(request) { loading.value = false }
        }
    }
}
