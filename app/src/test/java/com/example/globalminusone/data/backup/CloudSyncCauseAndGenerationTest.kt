package com.example.globalminusone.data.backup

import com.example.globalminusone.core.result.AppErrorKind
import kotlinx.serialization.SerializationException
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.security.GeneralSecurityException

class CloudSyncCauseAndGenerationTest {

    @After
    fun tearDown() {
        WebDavAutoSyncCoordinator.resetForTest()
    }

    @Test
    fun wrappedSerializationAndSecurityExceptionsAreClassifiedAsNonRetryableValidation() {
        val wrappedSer = IllegalStateException(
            "WebDAV 响应解析失败",
            SerializationException("unexpected token")
        )
        assertEquals(AppErrorKind.VALIDATION, CloudSyncErrorClassifier.classify(wrappedSer))
        assertFalse(WebDavAutoSyncCoordinator.isRetryableAutoSyncFailure(wrappedSer))

        val nestedSec = IllegalStateException(
            "wrapper",
            RuntimeException("inner", GeneralSecurityException("bad tag"))
        )
        assertEquals(AppErrorKind.VALIDATION, CloudSyncErrorClassifier.classify(nestedSec))
        assertFalse(WebDavAutoSyncCoordinator.isRetryableAutoSyncFailure(nestedSec))

        val wrappedTransientHttp = RuntimeException("outer", WebDavHttpException(503, "unavailable"))
        assertEquals(AppErrorKind.NETWORK, CloudSyncErrorClassifier.classify(wrappedTransientHttp))
        assertTrue(WebDavAutoSyncCoordinator.isRetryableAutoSyncFailure(wrappedTransientHttp))

        val wrappedAuthHttp = RuntimeException("outer", WebDavHttpException(401, "unauthorized"))
        assertEquals(AppErrorKind.AUTH, CloudSyncErrorClassifier.classify(wrappedAuthHttp))
        assertFalse(WebDavAutoSyncCoordinator.isRetryableAutoSyncFailure(wrappedAuthHttp))

        val wrappedIo = IllegalStateException("network", IOException("timeout"))
        assertEquals(AppErrorKind.NETWORK, CloudSyncErrorClassifier.classify(wrappedIo))
        assertTrue(WebDavAutoSyncCoordinator.isRetryableAutoSyncFailure(wrappedIo))
    }

    @Test
    fun lastSyncedDigestRejectsStaleGenerationWriteback() {
        WebDavAutoSyncCoordinator.resetForTest()
        assertTrue(
            WebDavAutoSyncCoordinator.commitSyncedDigestIfCurrent(
                digest = "digest-gen-2",
                expectedGeneration = 2L,
                currentGeneration = 2L
            )
        )
        assertEquals("digest-gen-2", WebDavAutoSyncCoordinator.peekCachedSyncedDigest(2L))
        assertEquals("", WebDavAutoSyncCoordinator.peekCachedSyncedDigest(3L))

        // Older generation finishing late must not overwrite newer digest.
        assertFalse(
            WebDavAutoSyncCoordinator.commitSyncedDigestIfCurrent(
                digest = "stale-gen-1",
                expectedGeneration = 1L,
                currentGeneration = 2L
            )
        )
        assertEquals("digest-gen-2", WebDavAutoSyncCoordinator.peekCachedSyncedDigest(2L))

        // Even if currentGeneration rolled to 3 while expectedGeneration is 2, commit must be rejected.
        assertFalse(
            WebDavAutoSyncCoordinator.commitSyncedDigestIfCurrent(
                digest = "late-gen-2",
                expectedGeneration = 2L,
                currentGeneration = 3L
            )
        )
        assertEquals("digest-gen-2", WebDavAutoSyncCoordinator.peekCachedSyncedDigest(2L))
        assertEquals("", WebDavAutoSyncCoordinator.peekCachedSyncedDigest(3L))
    }

    @Test
    fun validationExceptionsOutrankAuthAndConflictKeywordsAndConflictMatchIsCaseInsensitive() {
        // Strong typed validation/serialization/crypto failures must not be hijacked by auth/conflict keywords.
        assertEquals(
            AppErrorKind.VALIDATION,
            CloudSyncErrorClassifier.classify(IllegalArgumentException("选页备份包中存在未授权的浏览器或方案数据"))
        )
        assertEquals(
            AppErrorKind.VALIDATION,
            CloudSyncErrorClassifier.classify(IllegalArgumentException("备份模式冲突：configurationOnly 不能标记为完整备份"))
        )
        assertEquals(
            AppErrorKind.VALIDATION,
            CloudSyncErrorClassifier.classify(SerializationException("invalid_grant 字段解析失败"))
        )
        assertEquals(
            AppErrorKind.VALIDATION,
            CloudSyncErrorClassifier.classify(GeneralSecurityException("令牌解密校验失败"))
        )
        assertEquals(
            AppErrorKind.VALIDATION,
            CloudSyncErrorClassifier.classify(
                IllegalStateException("存在冲突或授权异常", SerializationException("corrupt json"))
            )
        )

        // Message-based conflict markers must match case-insensitively like auth markers.
        assertEquals(
            AppErrorKind.CONFLICT,
            CloudSyncErrorClassifier.classify(IllegalStateException("remote failed with http 409"))
        )
        assertEquals(
            AppErrorKind.CONFLICT,
            CloudSyncErrorClassifier.classify(IllegalStateException("precondition failed: http 412"))
        )
        assertEquals(
            AppErrorKind.AUTH,
            CloudSyncErrorClassifier.classify(IllegalStateException("auth rejected: http 401"))
        )
    }

    @Test
    fun retryableAutoSyncFailureCoversCaseInsensitiveHttp409And412WrappedCausesAndDirtyInputs() {
        // Case-insensitive auth & conflict markers must all be non-retryable.
        for (nonRetryableMsg in listOf(
            "http 401 unauthorized",
            "Http 403 Forbidden",
            "remote returned HTTP 409 conflict",
            "etag mismatch: http 409",
            "precondition failed (HTTP 412)",
            "precondition failed: http 412",
            "认证失败：账号密码错误",
            "远端文件冲突",
            "加密口令校验失败",
            "OAuth INVALID_GRANT"
        )) {
            assertFalse(
                "Expected non-retryable for '$nonRetryableMsg'",
                WebDavAutoSyncCoordinator.isRetryableAutoSyncFailure(IllegalStateException(nonRetryableMsg))
            )
            // Wrapped in an outer exception with an unrelated message must still classify non-retryable.
            val wrapped = RuntimeException("upload wrapper", IllegalStateException(nonRetryableMsg))
            assertFalse(
                "Expected wrapped non-retryable for '$nonRetryableMsg'",
                WebDavAutoSyncCoordinator.isRetryableAutoSyncFailure(wrapped)
            )
        }

        // Wrapped cause message conflict/auth also surfaces in CloudSyncErrorClassifier.
        assertEquals(
            AppErrorKind.CONFLICT,
            CloudSyncErrorClassifier.classify(RuntimeException("outer", IllegalStateException("http 412 stale")))
        )
        assertEquals(
            AppErrorKind.AUTH,
            CloudSyncErrorClassifier.classify(RuntimeException("outer", IllegalStateException("http 403 denied")))
        )

        // Dirty inputs: empty, blank, null message, or unknown transient failure remain retryable without crashing.
        assertTrue(WebDavAutoSyncCoordinator.isRetryableAutoSyncFailure(IllegalStateException("")))
        assertTrue(WebDavAutoSyncCoordinator.isRetryableAutoSyncFailure(IllegalStateException("   ")))
        assertTrue(WebDavAutoSyncCoordinator.isRetryableAutoSyncFailure(IllegalStateException()))
        assertTrue(WebDavAutoSyncCoordinator.isRetryableAutoSyncFailure(RuntimeException("temporary socket reset")))

        // Non-retryable typed HTTP codes stay non-retryable even when CloudSyncErrorClassifier maps them to NETWORK.
        assertFalse(WebDavAutoSyncCoordinator.isRetryableAutoSyncFailure(WebDavHttpException(404, "not found")))
        assertFalse(WebDavAutoSyncCoordinator.isRetryableAutoSyncFailure(WebDavHttpException(400, "bad request")))
        assertFalse(WebDavAutoSyncCoordinator.isRetryableAutoSyncFailure(WebDavHttpException(409, "conflict")))
        assertFalse(WebDavAutoSyncCoordinator.isRetryableAutoSyncFailure(WebDavHttpException(412, "precondition")))

        // Retryable typed HTTP codes stay retryable even when wrapped.
        assertTrue(WebDavAutoSyncCoordinator.isRetryableAutoSyncFailure(RuntimeException("outer", WebDavHttpException(408, "timeout"))))
        assertTrue(WebDavAutoSyncCoordinator.isRetryableAutoSyncFailure(RuntimeException("outer", WebDavHttpException(429, "rate limit"))))
        assertTrue(WebDavAutoSyncCoordinator.isRetryableAutoSyncFailure(RuntimeException("outer", WebDavHttpException(502, "bad gateway"))))
    }

    @Test
    fun mapCloudFailureReturnsUnmappedExceptionsWithoutThrowingAndPreservesTypedMappings() {
        val httpErr = WebDavHttpException(412, "conflict")
        assertSame(httpErr, CloudBackupArchiveHelper.mapCloudFailure("WebDAV", httpErr))

        val ioErr = IOException("socket timeout")
        val mappedIo = CloudBackupArchiveHelper.mapCloudFailure("WebDAV", ioErr)
        assertTrue(mappedIo is IllegalStateException)
        assertSame(ioErr, mappedIo.cause)

        val serErr = SerializationException("bad payload")
        val mappedSer = CloudBackupArchiveHelper.mapCloudFailure("WebDAV", serErr)
        assertTrue(mappedSer is IllegalStateException)
        assertSame(serErr, mappedSer.cause)

        val secErr = GeneralSecurityException("bad tag")
        val mappedSec = CloudBackupArchiveHelper.mapCloudFailure("WebDAV", secErr)
        assertTrue(mappedSec is IllegalArgumentException)
        assertSame(secErr, mappedSec.cause)

        // Default branch must return unmapped Throwable directly instead of throwing.
        val unmapped = UnsupportedOperationException("custom failure")
        assertSame(unmapped, CloudBackupArchiveHelper.mapCloudFailure("WebDAV", unmapped))
    }
}
