package com.example.globalminusone.core

import com.example.globalminusone.core.async.runCatchingCancellable
import com.example.globalminusone.core.result.AppErrorKind
import com.example.globalminusone.core.result.AppResult
import com.example.globalminusone.core.result.errorOrNull
import com.example.globalminusone.core.result.fold
import com.example.globalminusone.core.result.getOrNull
import com.example.globalminusone.core.result.isFailure
import com.example.globalminusone.core.result.isSuccess
import com.example.globalminusone.core.result.map
import com.example.globalminusone.core.result.toAppError
import com.example.globalminusone.core.result.toAppResult
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class CancellableCatchingAndAppResultTest {

    private class CustomCancellationException(msg: String) : CancellationException(msg)

    @Test
    fun runCatchingCancellable_capturesNormalExceptionsAndReturnsSuccessValue() {
        val ok = runCatchingCancellable { 42 }
        assertTrue(ok.isSuccess)
        assertEquals(42, ok.getOrNull())

        val boom = IOException("network reset")
        val failed = runCatchingCancellable<String> { throw boom }
        assertTrue(failed.isFailure)
        assertSame(boom, failed.exceptionOrNull())
    }

    @Test
    fun runCatchingCancellable_rethrowsCancellationExceptionAndSubclasses() {
        val plain = assertThrows(CancellationException::class.java) {
            runCatchingCancellable { throw CancellationException("cancelled") }
        }
        assertEquals("cancelled", plain.message)

        val sub = assertThrows(CustomCancellationException::class.java) {
            runCatchingCancellable { throw CustomCancellationException("sub-cancel") }
        }
        assertEquals("sub-cancel", sub.message)
    }

    @Test
    fun runCatchingCancellable_doesNotSwallowCoroutineWithTimeoutCancellation() = runTest {
        var caughtTimeout = false
        try {
            withTimeout(10L) {
                runCatchingCancellable {
                    delay(1_000L)
                    "unreachable"
                }
            }
        } catch (_: TimeoutCancellationException) {
            caughtTimeout = true
        }
        assertTrue("withTimeout CancellationException must propagate out of runCatchingCancellable", caughtTimeout)
    }

    @Test
    fun appResultHelpers_mapFoldAndPreserveCancellation() {
        val success: AppResult<Int> = Result.success(10).toAppResult(
            kind = AppErrorKind.STORAGE,
            code = "ST_OK",
            userMessage = "unused"
        )
        assertTrue(success.isSuccess)
        assertFalse(success.isFailure)
        assertNull(success.errorOrNull())
        assertEquals(20, success.map { it * 2 }.getOrNull())
        assertEquals("v=10", success.fold({ "v=$it" }, { "err" }))

        val ioErr = IOException("disk full")
        val failure: AppResult<Int> = Result.failure<Int>(ioErr).toAppResult(
            kind = AppErrorKind.STORAGE,
            code = "DISK_FULL",
            userMessage = "存储空间不足",
            recoverable = false
        )
        assertTrue(failure.isFailure)
        assertNull(failure.getOrNull())
        val appErr = failure.errorOrNull()!!
        assertEquals(AppErrorKind.STORAGE, appErr.kind)
        assertEquals("DISK_FULL", appErr.code)
        assertEquals("存储空间不足", appErr.userMessage)
        assertEquals("disk full", appErr.diagnosticDetail)
        assertFalse(appErr.recoverable)
        assertSame(ioErr, appErr.cause)
        assertEquals("err:DISK_FULL", failure.fold({ "ok" }, { "err:${it.code}" }))

        assertThrows(CancellationException::class.java) {
            CancellationException("abort").toAppError(AppErrorKind.NETWORK, "NET_ABORT", "已取消")
        }
    }
}
