package com.example.globalminusone.data.customcard

import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

internal data class PanelCustomCardImportTarget(
    val pageId: String? = null,
    val containerId: String? = null,
    val beforeComponentId: String? = null,
    val targetGridCell: Pair<Int, Int>? = null
)

internal data class PanelCustomCardImportResult(
    val sequence: Long,
    val target: PanelCustomCardImportTarget,
    val staged: StagedCustomCardPackage? = null,
    val fileName: String = "",
    val rawText: String = "",
    val errorMessage: String? = null,
    val cancelled: Boolean = false,
    val publishedAtMs: Long = System.currentTimeMillis()
)

/** Transient one-shot bridge delivering panel-initiated custom card file picks back to the overlay. */
internal object CustomCardPanelImportBridge {
    const val MAX_PENDING_AGE_MS = 60_000L
    private val seq = AtomicLong(0L)
    private val _pending = MutableStateFlow<PanelCustomCardImportResult?>(null)
    val pending: StateFlow<PanelCustomCardImportResult?> = _pending.asStateFlow()

    fun publish(
        target: PanelCustomCardImportTarget,
        staged: StagedCustomCardPackage? = null,
        fileName: String = "",
        rawText: String = "",
        errorMessage: String? = null,
        cancelled: Boolean = false,
        publishedAtMs: Long = System.currentTimeMillis()
    ): Long {
        val next = seq.incrementAndGet()
        _pending.value = PanelCustomCardImportResult(
            sequence = next,
            target = target,
            staged = staged,
            fileName = fileName,
            rawText = rawText,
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
