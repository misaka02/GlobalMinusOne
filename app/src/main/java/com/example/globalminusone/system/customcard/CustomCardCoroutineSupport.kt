package com.example.globalminusone.system.customcard

import kotlinx.coroutines.CancellationException

internal inline fun <T> runCatchingCancellable(block: () -> T): Result<T> =
    runCatching(block).onFailure { if (it is CancellationException) throw it }
