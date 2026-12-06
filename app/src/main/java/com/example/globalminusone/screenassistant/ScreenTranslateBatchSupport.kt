package com.example.globalminusone.screenassistant

import com.example.globalminusone.system.customcard.runCatchingCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull

internal const val LLM_BATCH_CONCURRENCY = 2
internal const val FALLBACK_ITEM_CONCURRENCY = 3
internal const val FALLBACK_TOTAL_BUDGET_MS = 12_000L

internal data class LlmBatchTranslateOutcome(
    val blocks: List<ScreenTextBlock>,
    val succeededBatches: Int,
    val failedBatches: Int,
    val firstError: Throwable?
)

internal data class BoundedFallbackOutcome(
    val items: List<String>,
    val timedOut: Boolean
)

internal class FallbackRequestBudget(totalBudgetMs: Long = FALLBACK_TOTAL_BUDGET_MS) {
    private var remainingMs: Long = totalBudgetMs.coerceAtLeast(1L)

    fun remainingBudgetMs(): Long = remainingMs

    fun consumeElapsed(elapsedMs: Long, timedOut: Boolean) {
        remainingMs = if (timedOut) 0L else (remainingMs - elapsedMs.coerceAtLeast(1L)).coerceAtLeast(0L)
    }
}

internal suspend fun translateChunkWithRequestBudget(
    chunk: List<String>,
    maxConcurrency: Int,
    budget: FallbackRequestBudget,
    translateSingle: suspend (String) -> String
): BoundedFallbackOutcome {
    val rem = budget.remainingBudgetMs()
    if (rem <= 0L) return BoundedFallbackOutcome(chunk, timedOut = true)
    val t0 = System.nanoTime()
    val outcome = translateItemsWithBoundedFallback(chunk, maxConcurrency, rem, translateSingle)
    budget.consumeElapsed((System.nanoTime() - t0) / 1_000_000L, outcome.timedOut)
    return outcome
}

/**
 * Translates text block chunks concurrently up to [maxConcurrency] while preserving input order
 * and retaining already-translated chunks if another chunk fails.
 */
internal suspend fun translateLlmBatchesConcurrently(
    blocks: List<ScreenTextBlock>,
    batchSize: Int = 24,
    maxConcurrency: Int = LLM_BATCH_CONCURRENCY,
    translateBatch: suspend (List<ScreenTextBlock>) -> Result<List<ScreenTextBlock>>
): LlmBatchTranslateOutcome {
    if (blocks.isEmpty()) return LlmBatchTranslateOutcome(emptyList(), 0, 0, null)
    val batches = blocks.chunked(batchSize.coerceAtLeast(1))
    val semaphore = Semaphore(maxConcurrency.coerceAtLeast(1))
    val outcomes = coroutineScope {
        batches.map { batch ->
            async {
                semaphore.withPermit {
                    runCatchingCancellable { translateBatch(batch) }
                        .getOrElse { Result.failure(it) }
                }
            }
        }.awaitAll()
    }
    return mergeLlmBatchOutcomes(blocks.size, batches, outcomes)
}

private fun mergeLlmBatchOutcomes(
    totalCount: Int,
    batches: List<List<ScreenTextBlock>>,
    outcomes: List<Result<List<ScreenTextBlock>>>
): LlmBatchTranslateOutcome {
    val merged = ArrayList<ScreenTextBlock>(totalCount)
    var succeeded = 0
    var failed = 0
    var firstError: Throwable? = null
    outcomes.forEachIndexed { idx, res ->
        val origBatch = batches[idx]
        val translated = res.getOrNull()
        if (translated != null) {
            succeeded++
            origBatch.forEachIndexed { pos, b -> merged.add(translated.getOrNull(pos) ?: b) }
        } else {
            failed++
            if (firstError == null) firstError = res.exceptionOrNull()
            merged.addAll(origBatch)
        }
    }
    return LlmBatchTranslateOutcome(merged, succeeded, failed, firstError)
}

/**
 * Fallback per-item translator capped by [maxConcurrency] and bounded by [totalBudgetMs].
 * Any item that fails or misses the time budget retains its original text.
 */
internal suspend fun translateItemsWithBoundedFallback(
    items: List<String>,
    maxConcurrency: Int = FALLBACK_ITEM_CONCURRENCY,
    totalBudgetMs: Long = FALLBACK_TOTAL_BUDGET_MS,
    translateSingle: suspend (String) -> String
): BoundedFallbackOutcome {
    if (items.isEmpty()) return BoundedFallbackOutcome(emptyList(), timedOut = false)
    val results = items.toMutableList()
    val semaphore = Semaphore(maxConcurrency.coerceAtLeast(1))
    val completed = withTimeoutOrNull(totalBudgetMs.coerceAtLeast(1L)) {
        coroutineScope {
            items.mapIndexed { idx, item ->
                async {
                    semaphore.withPermit {
                        translateSingleFallback(item, translateSingle)?.let { results[idx] = it }
                    }
                }
            }.awaitAll()
        }
        true
    }
    return BoundedFallbackOutcome(results.toList(), timedOut = completed == null)
}

private suspend fun translateSingleFallback(
    item: String,
    translateSingle: suspend (String) -> String
): String? = runCatchingCancellable { translateSingle(item) }
    .getOrNull()
    ?.takeIf { it.isNotBlank() }
