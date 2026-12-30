package com.example.globalminusone.core.async

import kotlinx.coroutines.CancellationException

/**
 * Cancellation- and fatal-Error-safe replacement for standard-library [runCatching].
 * Rethrows [CancellationException] (and any subclass) and JVM [Error] (such as
 * [OutOfMemoryError], [StackOverflowError], [LinkageError], [AssertionError]) immediately
 * so structured coroutine cancellation and fatal VM errors are never swallowed.
 */
@Suppress("TooGenericExceptionCaught")
inline fun <T> runCatchingCancellable(block: () -> T): Result<T> =
    try {
        Result.success(block())
    } catch (c: CancellationException) {
        throw c
    } catch (e: Exception) {
        Result.failure(e)
    }
