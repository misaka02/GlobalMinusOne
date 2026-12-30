package com.example.globalminusone.backup

import com.example.globalminusone.data.backup.WebDavEncryptedArchiveCodec
import com.example.globalminusone.data.backup.WebDavSyncClient
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress
import java.net.URL

class WebDavCodecAndUrlResolverTest {

    @Test
    fun `webdav e2e codec round-trips payload and detects wrong passphrase or tampering`() {
        val plain = "PK-mock-backup-archive-payload-1234567890".toByteArray(Charsets.UTF_8)
        val encA = WebDavEncryptedArchiveCodec.encryptSnapshot(plain, "passphrase-alpha", iterations = 10_000)
        val encB = WebDavEncryptedArchiveCodec.encryptSnapshot(plain, "passphrase-alpha", iterations = 10_000)

        assertTrue(WebDavEncryptedArchiveCodec.isEncryptedSnapshot(encA))
        assertFalse(encA.contentEquals(encB))
        assertArrayEquals(plain, WebDavEncryptedArchiveCodec.decryptSnapshot(encA, "passphrase-alpha"))

        assertTrue(runCatching { WebDavEncryptedArchiveCodec.decryptSnapshot(encA, "wrong-pass") }.isFailure)
        assertTrue(runCatching { WebDavEncryptedArchiveCodec.encryptSnapshot(plain, "12345") }.isFailure)

        val tamperedBody = encA.clone().apply { this[size - 2] = (this[size - 2].toInt() xor 0xFF).toByte() }
        assertTrue(runCatching { WebDavEncryptedArchiveCodec.decryptSnapshot(tamperedBody, "passphrase-alpha") }.isFailure)

        val tamperedHeader = encA.clone().apply { this[6] = (this[6].toInt() xor 0x01).toByte() }
        assertTrue(runCatching { WebDavEncryptedArchiveCodec.decryptSnapshot(tamperedHeader, "passphrase-alpha") }.isFailure)
    }

    @Test
    fun `webdav remote url resolver enforces https for public servers and blocks traversal`() {
        val httpsUrl = WebDavEncryptedArchiveCodec.resolveWebDavRemoteFileUrl(
            "https://dav.jianguoyun.com/dav/",
            "GlobalMinusOne/snapshot-v1.gmo.enc"
        )
        assertTrue(httpsUrl.isSuccess)
        assertTrue(httpsUrl.getOrThrow().toString() == "https://dav.jianguoyun.com/dav/GlobalMinusOne/snapshot-v1.gmo.enc")

        val lanHttp = WebDavEncryptedArchiveCodec.resolveWebDavRemoteFileUrl("http://192.168.1.10:5244/dav", "")
        assertTrue(lanHttp.isSuccess)
        assertTrue(lanHttp.getOrThrow().toString().endsWith("/dav/GlobalMinusOne/snapshot-v1.gmo.enc"))

        val publicHttp = WebDavEncryptedArchiveCodec.resolveWebDavRemoteFileUrl(
            "http://example.com/dav",
            "snap.gmo.enc"
        )
        assertTrue(publicHttp.isFailure)

        val traversal = WebDavEncryptedArchiveCodec.resolveWebDavRemoteFileUrl(
            "https://dav.example.com/dav",
            "../secret.zip"
        )
        assertTrue(traversal.isFailure)

        assertTrue(
            WebDavEncryptedArchiveCodec.resolveWebDavRemoteFileUrl("http://[fd00::10]:5244/dav", "snap.gmo.enc").isSuccess
        )
        assertTrue(WebDavEncryptedArchiveCodec.validateWebDavBaseUrl("http://nas.local/dav", verifyDnsOnConnect = false).isFailure)
        assertTrue(
            WebDavEncryptedArchiveCodec.validateWebDavBaseUrl("http://nas.local/dav", verifyDnsOnConnect = true) {
                arrayOf(InetAddress.getByAddress("nas.local", byteArrayOf(10, 0, 0, 2)))
            }.isSuccess
        )

        assertTrue(WebDavSyncClient.isAcceptableMkcolStatus(201))
        assertTrue(WebDavSyncClient.isAcceptableMkcolStatus(405))
        assertFalse(WebDavSyncClient.isAcceptableMkcolStatus(403))
        assertFalse(WebDavSyncClient.isAcceptableMkcolStatus(302))

        val encodedDirs = WebDavSyncClient.computeWebDavParentDirs(
            baseUrl = URL("https://dav.example.com/dav%20folder"),
            targetUrl = URL("https://dav.example.com/dav%20folder/My%20Sync/snap.gmo.enc")
        )
        assertEquals(1, encodedDirs.size)
        assertEquals("https://dav.example.com/dav%20folder/My%20Sync/", encodedDirs[0].toString())

        assertFalse(WebDavSyncClient.hasRemoteConflict("\"etag-1\"", remoteExists = false, remoteValidator = ""))
        assertFalse(WebDavSyncClient.hasRemoteConflict("\"etag-1\"", remoteExists = true, remoteValidator = "\"etag-1\""))
        assertTrue(WebDavSyncClient.hasRemoteConflict("\"etag-1\"", remoteExists = true, remoteValidator = "\"etag-2\""))
        assertTrue(WebDavSyncClient.hasRemoteConflict("\"etag-1\"", remoteExists = true, remoteValidator = ""))
        assertTrue(WebDavSyncClient.hasRemoteConflict("", remoteExists = true, remoteValidator = "\"etag-1\""))
    }
}
