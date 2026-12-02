package com.example.globalminusone.data.backup

import com.example.globalminusone.data.panels.PanelsImportArchive
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

internal data class PanelBackupPageImportResult(
    val sequence: Long,
    val nativeBackup: DecodedNativeBackup? = null,
    val panelsArchive: PanelsImportArchive? = null,
    val errorMessage: String? = null,
    val cancelled: Boolean = false,
    val publishedAtMs: Long = System.currentTimeMillis()
)

/** Transient one-shot bridge delivering panel-initiated backup/Panels page picks back to the overlay. */
internal object PanelBackupPageImportBridge {
    const val MAX_PENDING_AGE_MS = 60_000L
    private val seq = AtomicLong(0L)
    private val _pending = MutableStateFlow<PanelBackupPageImportResult?>(null)
    val pending: StateFlow<PanelBackupPageImportResult?> = _pending.asStateFlow()

    fun publish(
        nativeBackup: DecodedNativeBackup? = null,
        panelsArchive: PanelsImportArchive? = null,
        errorMessage: String? = null,
        cancelled: Boolean = false,
        publishedAtMs: Long = System.currentTimeMillis()
    ): Long {
        val next = seq.incrementAndGet()
        _pending.value = PanelBackupPageImportResult(
            sequence = next,
            nativeBackup = nativeBackup,
            panelsArchive = panelsArchive,
            errorMessage = errorMessage,
            cancelled = cancelled,
            publishedAtMs = publishedAtMs
        )
        return next
    }

    fun pruneIfExpired(nowMs: Long = System.currentTimeMillis()): Boolean {
        val cur = _pending.value ?: return false
        val age = nowMs - cur.publishedAtMs
        if (age in 0L..MAX_PENDING_AGE_MS) return false
        return _pending.compareAndSet(cur, null)
    }

    fun consume(sequence: Long): Boolean {
        val cur = _pending.value ?: return false
        if (cur.sequence != sequence) return false
        return _pending.compareAndSet(cur, null)
    }

    fun clear() {
        _pending.value = null
    }
}
