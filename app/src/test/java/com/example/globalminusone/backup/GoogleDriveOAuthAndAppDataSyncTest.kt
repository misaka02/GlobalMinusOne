package com.example.globalminusone.backup

import com.example.globalminusone.data.GlobalMinusOneState
import com.example.globalminusone.data.backup.CloudBackupArchiveHelper
import com.example.globalminusone.data.backup.CloudBackupProvider
import com.example.globalminusone.data.backup.DecodedNativeBackup
import com.example.globalminusone.data.backup.GoogleDriveAuthStore
import com.example.globalminusone.data.backup.GoogleDriveSyncClient
import com.example.globalminusone.data.backup.GoogleOAuthCallbackEvent
import com.example.globalminusone.data.backup.NativeBackupCodec
import com.example.globalminusone.data.backup.NativeBackupPayload
import com.example.globalminusone.data.backup.WebDavEncryptedArchiveCodec
import com.example.globalminusone.data.storage.AppPrefs
import com.example.globalminusone.data.storage.AppPrefsPolicy
import com.sun.net.httpserver.HttpServer
import java.io.ByteArrayOutputStream
import java.net.InetSocketAddress
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GoogleDriveOAuthAndAppDataSyncTest {

    @After
    fun tearDown() {
        GoogleDriveAuthStore.resetPendingSessionForTest()
    }

    @Test
    fun pkceS256MatchesRfc7636TestVector() {
        val verifier = "dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk"
        val expectedChallenge = "E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM"
        assertEquals(expectedChallenge, GoogleDriveAuthStore.computeCodeChallengeS256(verifier))

        val generated = GoogleDriveAuthStore.generateCodeVerifier()
        assertTrue(generated.length in 43..128)
        assertFalse(generated.contains("="))
        assertFalse(generated.contains("+"))
        assertFalse(generated.contains("/"))
    }

    @Test
    fun oauthCallbackEnforcesCsrfStateExpiryAndOneShotConsumption() {
        val startMs = 1_000_000L
        val authUrl = GoogleDriveAuthStore.beginAuthorization("client-123.apps.googleusercontent.com", startMs)
            .getOrThrow()
        assertTrue(authUrl.contains("scope=https%3A%2F%2Fwww.googleapis.com%2Fauth%2Fdrive.appdata"))
        assertTrue(authUrl.contains("code_challenge_method=S256"))
        assertTrue(authUrl.contains("access_type=offline"))

        val stateParam = extractQueryParam(authUrl, "state")
        assertTrue(stateParam.length >= 20)

        // Wrong scheme/host rejected silently.
        assertFalse(
            GoogleDriveAuthStore.deliverCallbackParameters(
                scheme = "https", host = "evil.example", code = "abc",
                state = stateParam, error = null, errorDescription = null, nowMs = startMs + 5_000L
            )
        )

        // Mismatched CSRF state rejected and does not consume pending session.
        assertFalse(
            GoogleDriveAuthStore.deliverCallbackParameters(
                scheme = GoogleDriveAuthStore.REDIRECT_SCHEME,
                host = GoogleDriveAuthStore.REDIRECT_HOST,
                code = "forged-code",
                state = "wrong-state",
                error = null,
                errorDescription = null,
                nowMs = startMs + 5_000L
            )
        )
        assertTrue(GoogleDriveAuthStore.callbackEvent.value is GoogleOAuthCallbackEvent.Failed)

        // Valid state accepted once.
        assertTrue(
            GoogleDriveAuthStore.deliverCallbackParameters(
                scheme = GoogleDriveAuthStore.REDIRECT_SCHEME,
                host = GoogleDriveAuthStore.REDIRECT_HOST,
                code = "valid-auth-code",
                state = stateParam,
                error = null,
                errorDescription = null,
                nowMs = startMs + 10_000L
            )
        )
        val received = GoogleDriveAuthStore.callbackEvent.value as? GoogleOAuthCallbackEvent.CodeReceived
        assertNotNull(received)
        assertEquals("valid-auth-code", received?.code)
        assertEquals("client-123.apps.googleusercontent.com", received?.clientId)

        // Replay with the same state fails because session was consumed.
        assertFalse(
            GoogleDriveAuthStore.deliverCallbackParameters(
                scheme = GoogleDriveAuthStore.REDIRECT_SCHEME,
                host = GoogleDriveAuthStore.REDIRECT_HOST,
                code = "valid-auth-code",
                state = stateParam,
                error = null,
                errorDescription = null,
                nowMs = startMs + 11_000L
            )
        )

        // Expired session rejected.
        val authUrl2 = GoogleDriveAuthStore.beginAuthorization("client-123", startMs).getOrThrow()
        val state2 = extractQueryParam(authUrl2, "state")
        assertTrue(
            GoogleDriveAuthStore.deliverCallbackParameters(
                scheme = GoogleDriveAuthStore.REDIRECT_SCHEME,
                host = GoogleDriveAuthStore.REDIRECT_HOST,
                code = "late-code",
                state = state2,
                error = null,
                errorDescription = null,
                nowMs = startMs + 11 * 60 * 1000L
            )
        )
        assertTrue(GoogleDriveAuthStore.callbackEvent.value is GoogleOAuthCallbackEvent.Failed)
    }

    @Test
    fun endpointValidationBlocksNonGoogleAndCleartextHosts() {
        GoogleDriveSyncClient.validateGoogleApiEndpoint("https://www.googleapis.com/drive/v3/files")
        GoogleDriveSyncClient.validateGoogleApiEndpoint("https://oauth2.googleapis.com/token")
        GoogleDriveSyncClient.validateGoogleApiEndpoint("http://127.0.0.1:8080/drive/v3/files")

        val rejected = listOf(
            "http://www.googleapis.com/drive/v3/files",
            "https://evil.example.com/drive/v3/files"
        )
        rejected.forEach { badUrl ->
            var threw = false
            try {
                GoogleDriveSyncClient.validateGoogleApiEndpoint(badUrl)
            } catch (_: IllegalArgumentException) {
                threw = true
            }
            assertTrue("Expected rejection for $badUrl", threw)
        }
    }

    @Test
    fun googleDrivePrefsSpecIsSecretNeverBackup() {
        assertEquals(AppPrefsPolicy.SECRET_NEVER_BACKUP, AppPrefs.GOOGLE_DRIVE_SYNC.policy)
        assertFalse(AppPrefs.backupCompanionSpecs.containsKey(AppPrefs.GOOGLE_DRIVE_SYNC.name))
        assertEquals(AppPrefs.GOOGLE_DRIVE_SYNC, AppPrefs.byName[AppPrefs.GOOGLE_DRIVE_SYNC.name])
    }

    @Test
    fun driveClientRoundtripsOAuthTokensAndEncryptedAppDataSnapshot() = runBlocking {
        val storedBytes = AtomicReference<ByteArray?>(null)
        val storedFileId = AtomicReference<String?>(null)
        val lastTokenForm = AtomicReference<String>("")
        val lastPatchOverride = AtomicReference<String>("")

        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        try {
            server.createContext("/token") { ex ->
                val form = ex.requestBody.readBytes().toString(StandardCharsets.UTF_8)
                lastTokenForm.set(form)
                val resp = """{"access_token":"tok_abc","expires_in":3600,"refresh_token":"ref_xyz"}"""
                    .toByteArray(StandardCharsets.UTF_8)
                ex.responseHeaders.add("Content-Type", "application/json")
                ex.sendResponseHeaders(200, resp.size.toLong())
                ex.responseBody.use { it.write(resp) }
            }
            server.createContext("/drive/v3/files") { ex ->
                val query = ex.requestURI.rawQuery.orEmpty()
                val path = ex.requestURI.path
                if (query.contains("alt=media")) {
                    val data = storedBytes.get() ?: ByteArray(0)
                    ex.sendResponseHeaders(200, data.size.toLong())
                    ex.responseBody.use { it.write(data) }
                } else {
                    assertTrue(query.contains("spaces=appDataFolder"))
                    val id = storedFileId.get()
                    val json = if (id == null) {
                        """{"files":[]}"""
                    } else {
                        val size = storedBytes.get()?.size ?: 0
                        """{"files":[{"id":"$id","name":"${GoogleDriveSyncClient.SNAPSHOT_FILE_NAME}","modifiedTime":"2026-12-13T08:00:00Z","size":"$size","md5Checksum":"abc123"}]}"""
                    }
                    val resp = json.toByteArray(StandardCharsets.UTF_8)
                    ex.responseHeaders.add("Content-Type", "application/json")
                    ex.sendResponseHeaders(200, resp.size.toLong())
                    ex.responseBody.use { it.write(resp) }
                }
            }
            server.createContext("/upload/drive/v3/files") { ex ->
                val path = ex.requestURI.path
                val body = ex.requestBody.readBytes()
                if (path.endsWith("/file_001")) {
                    lastPatchOverride.set(ex.requestHeaders.getFirst("X-HTTP-Method-Override").orEmpty())
                    storedBytes.set(body)
                } else {
                    val headerMarker = "Content-Type: application/octet-stream\r\n\r\n".toByteArray(StandardCharsets.UTF_8)
                    val idx = indexOfBytes(body, headerMarker)
                    assertTrue("Multipart binary payload missing", idx >= 0)
                    val start = idx + headerMarker.size
                    val tailMarker = "\r\n--".toByteArray(StandardCharsets.UTF_8)
                    val end = indexOfBytes(body, tailMarker, start)
                    assertTrue("Multipart closing boundary missing", end > start)
                    storedBytes.set(body.copyOfRange(start, end))
                    storedFileId.set("file_001")
                }
                val size = storedBytes.get()?.size ?: 0
                val resp = """{"id":"file_001","modifiedTime":"2026-12-13T08:05:00Z","size":"$size","md5Checksum":"def456"}"""
                    .toByteArray(StandardCharsets.UTF_8)
                ex.responseHeaders.add("Content-Type", "application/json")
                ex.sendResponseHeaders(200, resp.size.toLong())
                ex.responseBody.use { it.write(resp) }
            }
            server.start()
            val base = "http://127.0.0.1:${server.address.port}"

            // 1. Token exchange + refresh
            val exchanged = GoogleDriveSyncClient.exchangeAuthorizationCode(
                code = "code_1",
                codeVerifier = "dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk",
                clientId = "cid_1",
                tokenEndpoint = "$base/token"
            ).getOrThrow()
            assertEquals("tok_abc", exchanged.accessToken)
            assertEquals("ref_xyz", exchanged.refreshToken)
            assertTrue(lastTokenForm.get().contains("grant_type=authorization_code"))
            assertTrue(lastTokenForm.get().contains("code_verifier="))

            val refreshed = GoogleDriveSyncClient.refreshAccessToken(
                refreshToken = "ref_xyz",
                clientId = "cid_1",
                tokenEndpoint = "$base/token"
            ).getOrThrow()
            assertEquals("tok_abc", refreshed.accessToken)
            assertTrue(lastTokenForm.get().contains("grant_type=refresh_token"))

            // 2. Drive transport probe -> create -> update -> download -> decrypt
            val client = GoogleDriveSyncClient(
                accessTokenProvider = { Result.success("tok_abc") },
                driveApiBaseUrl = "$base/drive/v3",
                driveUploadBaseUrl = "$base/upload/drive/v3"
            )
            assertEquals(CloudBackupProvider.GOOGLE_DRIVE, client.provider)
            assertFalse(client.probe().getOrThrow().exists)

            val payload = NativeBackupPayload(state = GlobalMinusOneState())
            val zipOut = ByteArrayOutputStream()
            NativeBackupCodec.write(zipOut, DecodedNativeBackup(payload = payload, assets = emptyMap()))
            val encrypted1 = WebDavEncryptedArchiveCodec.encryptSnapshot(zipOut.toByteArray(), "secret-pass-123")

            val createdMeta = client.upload(encrypted1).getOrThrow()
            assertTrue(createdMeta.exists)
            assertEquals("file_001", createdMeta.remoteId)
            assertTrue(client.probe().getOrThrow().exists)

            val encrypted2 = WebDavEncryptedArchiveCodec.encryptSnapshot(zipOut.toByteArray(), "secret-pass-123")
            val updatedMeta = client.upload(encrypted2).getOrThrow()
            assertEquals("file_001", updatedMeta.remoteId)
            assertEquals("PATCH", lastPatchOverride.get())

            val (downloadedBytes, downloadedMeta) = client.download().getOrThrow()
            assertTrue(downloadedMeta.exists)
            assertArrayEquals(encrypted2, downloadedBytes)

            val decoded = CloudBackupArchiveHelper.decryptAndDecodeSnapshot(downloadedBytes, "secret-pass-123")
            assertEquals(payload.state.pages.size, decoded.payload.state.pages.size)

            val wrongPass = runCatching {
                CloudBackupArchiveHelper.decryptAndDecodeSnapshot(downloadedBytes, "wrong-passphrase")
            }
            assertTrue(wrongPass.isFailure)
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun driveClientProbeFollowsNextPageTokenWhenFirstPageIsEmpty() = runBlocking {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        try {
            server.createContext("/drive/v3/files") { ex ->
                val query = ex.requestURI.rawQuery.orEmpty()
                assertTrue(query.contains("orderBy=modifiedTime+desc") || query.contains("orderBy=modifiedTime%20desc"))
                val json = if (query.contains("pageToken=tok2")) {
                    """{"files":[{"id":"file_page2","name":"${GoogleDriveSyncClient.SNAPSHOT_FILE_NAME}","modifiedTime":"2026-12-13T09:00:00Z","size":"1234","md5Checksum":"xyz"}]}"""
                } else {
                    """{"nextPageToken":"tok2","files":[]}"""
                }
                val resp = json.toByteArray(StandardCharsets.UTF_8)
                ex.responseHeaders.add("Content-Type", "application/json")
                ex.sendResponseHeaders(200, resp.size.toLong())
                ex.responseBody.use { it.write(resp) }
            }
            server.start()
            val base = "http://127.0.0.1:${server.address.port}"
            val client = GoogleDriveSyncClient(
                accessTokenProvider = { Result.success("tok_abc") },
                driveApiBaseUrl = "$base/drive/v3",
                driveUploadBaseUrl = "$base/upload/drive/v3"
            )
            val meta = client.probe().getOrThrow()
            assertTrue(meta.exists)
            assertEquals("file_page2", meta.remoteId)
        } finally {
            server.stop(0)
        }
    }

    private fun extractQueryParam(url: String, key: String): String {
        val query = url.substringAfter('?', "")
        return query.split('&')
            .mapNotNull { part ->
                val idx = part.indexOf('=')
                if (idx <= 0) null else part.substring(0, idx) to URLDecoder.decode(part.substring(idx + 1), "UTF-8")
            }
            .firstOrNull { it.first == key }?.second.orEmpty()
    }

    private fun indexOfBytes(haystack: ByteArray, needle: ByteArray, fromIndex: Int = 0): Int {
        outer@ for (i in fromIndex..(haystack.size - needle.size)) {
            for (j in needle.indices) {
                if (haystack[i + j] != needle[j]) continue@outer
            }
            return i
        }
        return -1
    }
}
