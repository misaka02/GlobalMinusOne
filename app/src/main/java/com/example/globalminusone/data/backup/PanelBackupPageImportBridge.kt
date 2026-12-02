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
    val cancelled: Boolean = false
)

/** Transient one-shot bridge delivering panel-initiated backup/Panels page picks back to the overlay. */
internal object PanelBackupPageImportBridge {
    private val seq = AtomicLong(0L)
    private val _pending = MutableStateFlow<PanelBackupPageImportResult?>(null)
    val pending: StateFlow<PanelBackupPageImportResult?> = _pending.asStateFlow()

    fun publish(
        nativeBackup: DecodedNativeBackup? = null,
        panelsArchive: PanelsImportArchive? = null,
        errorMessage: String? = null,
        cancelled: Boolean = false
    ): Long {
        val next = seq.incrementAndGet()
        _pending.value = PanelBackupPageImportResult(
            sequence = next,
            nativeBackup = nativeBackup,
            panelsArchive = panelsArchive,
            errorMessage = errorMessage,
            cancelled = cancelled
        )
        return next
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
