package com.example.globalminusone

import android.security.keystore.KeyPermanentlyInvalidatedException
import com.example.globalminusone.data.backup.GitHubDevicePollOutcome
import com.example.globalminusone.data.backup.GoogleDriveAuthStore
import com.example.globalminusone.data.backup.GoogleDriveSyncClient
import com.example.globalminusone.data.backup.GoogleOAuthCallbackEvent
import com.example.globalminusone.data.backup.PendingGitHubDeviceSession
import com.example.globalminusone.data.backup.decodePendingGitHubDeviceSession
import com.example.globalminusone.data.backup.encodePendingGitHubDeviceSession
import com.example.globalminusone.data.backup.isRetryableGitHubPollError
import com.example.globalminusone.data.backup.pollGitHubDeviceFlow
import com.example.globalminusone.data.security.isTerminalKeystoreInvalidation
import com.example.globalminusone.ui.panel.shell.CommandSheetReturnState
import com.example.globalminusone.ui.panel.shell.CommandSheetSubmenu
import com.sun.net.httpserver.HttpServer
import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.SocketException
import java.nio.charset.StandardCharsets
import java.security.InvalidKeyException
import java.security.UnrecoverableKeyException
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class V2421CloudAuthAndCommandSheetBackTest {

    @After
    fun tearDown() {
        GoogleDriveAuthStore.resetPendingSessionForTest()
    }

    private fun srcFile(relative: String): String {
        val found = listOf(File(relative), File("app/$relative")).firstOrNull { it.isFile }
        assertNotNull("Expected source file $relative", found)
        return found!!.readText(Charsets.UTF_8)
    }

    @Test
    fun googleOAuthCallbackConsumeIsAtomicOneShotAndEntryNeverSelfCancels() {
        val startMs = 2_000_000L
        val authUrl = GoogleDriveAuthStore.beginAuthorization("cid-1.apps.googleusercontent.com", startMs).getOrThrow()
        val state = authUrl.substringAfter("state=").substringBefore('&')
        assertTrue(
            GoogleDriveAuthStore.deliverCallbackParameters(
                scheme = GoogleDriveAuthStore.REDIRECT_SCHEME,
                host = null,
                path = GoogleDriveAuthStore.REDIRECT_PATH,
                code = "auth-code-99",
                state = state,
                error = null,
                errorDescription = null,
                nowMs = startMs + 1_000L
            )
        )
        val ev = GoogleDriveAuthStore.callbackEvent.value as? GoogleOAuthCallbackEvent.CodeReceived
        assertNotNull(ev)
        assertFalse(GoogleDriveAuthStore.consumeCallbackEvent(ev!!.eventId + 1L))
        assertTrue(GoogleDriveAuthStore.consumeCallbackEvent(ev.eventId))
        assertFalse(GoogleDriveAuthStore.consumeCallbackEvent(ev.eventId))
        assertNull(GoogleDriveAuthStore.callbackEvent.value)

        val entry = srcFile("src/main/java/com/example/globalminusone/ui/settings/GoogleDriveSyncEntry.kt")
        assertFalse(
            "GoogleDriveSyncEntry must not key LaunchedEffect on callbackEvent (causes self-cancellation)",
            entry.contains("LaunchedEffect(callbackEvent)")
        )
        assertTrue(entry.contains("GoogleDriveAuthStore.callbackEvent.collect"))
        assertTrue(entry.contains("withContext(NonCancellable)"))
    }

    @Test
    fun googleDriveClientAutoRefreshesOnceOnHttp401() = runTest {
        val calls = AtomicInteger(0)
        val refreshCalls = AtomicInteger(0)
        val server = HttpServer.create(InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), 0)
        server.createContext("/drive/v3/files") { ex ->
            calls.incrementAndGet()
            val auth = ex.requestHeaders.getFirst("Authorization").orEmpty()
            if (auth == "Bearer stale-token") {
                val body = """{"error":{"code":401,"message":"Invalid Credentials"}}""".toByteArray(StandardCharsets.UTF_8)
                ex.sendResponseHeaders(401, body.size.toLong())
                ex.responseBody.use { it.write(body) }
            } else {
                val body = """{"files":[{"id":"f1","name":"backup.gmo.enc","size":"128","modifiedTime":"2026-12-14T10:00:00Z"}]}"""
                    .toByteArray(StandardCharsets.UTF_8)
                ex.sendResponseHeaders(200, body.size.toLong())
                ex.responseBody.use { it.write(body) }
            }
        }
        server.start()
        try {
            val base = "http://127.0.0.1:${server.address.port}/drive/v3"
            val client = GoogleDriveSyncClient(
                accessTokenProvider = { Result.success("stale-token") },
                driveApiBaseUrl = base,
                driveUploadBaseUrl = base,
                forceRefreshTokenProvider = {
                    refreshCalls.incrementAndGet()
                    Result.success("fresh-token")
                }
            )
            val files = client.listFiles().getOrThrow()
            assertEquals(1, files.size)
            assertEquals("backup.gmo.enc", files[0].name)
            assertEquals(1, refreshCalls.get())
            assertEquals(2, calls.get())
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun githubPendingDeviceSessionCodecAndTransientPollRetry() = runTest {
        val session = PendingGitHubDeviceSession(
            deviceCode = "dev-code-xyz",
            userCode = "1234-ABCD",
            verificationUri = "https://github.com/login/device",
            expiresAtMs = 9_000_000L,
            intervalSeconds = 5
        )
        val encoded = encodePendingGitHubDeviceSession(session)
        val decoded = decodePendingGitHubDeviceSession(encoded)
        assertNotNull(decoded)
        assertEquals(session.deviceCode, decoded!!.deviceCode)
        assertEquals(session.userCode, decoded.userCode)
        assertEquals(session.verificationUri, decoded.verificationUri)
        assertEquals(session.expiresAtMs, decoded.expiresAtMs)
        assertEquals(session.intervalSeconds, decoded.intervalSeconds)
        assertNull(decodePendingGitHubDeviceSession("corrupt"))
        assertNull(decodePendingGitHubDeviceSession("a\nb\nc\nnotnum\n5"))

        assertTrue(isRetryableGitHubPollError(SocketException("Network unreachable")))
        assertTrue(isRetryableGitHubPollError(IllegalStateException("wrapped", IOException("frozen"))))
        assertFalse(isRetryableGitHubPollError(IllegalArgumentException("bad_verification_code")))

        val attempts = AtomicInteger(0)
        var now = 8_000_000L
        val msg = pollGitHubDeviceFlow(
            session = session,
            immediateFirstPoll = true,
            nowProvider = { now },
            sleepFn = { now += it },
            pollFn = { _, _ ->
                when (attempts.incrementAndGet()) {
                    1 -> Result.failure(IllegalStateException("background network frozen", SocketException("EPERM")))
                    2 -> Result.success(GitHubDevicePollOutcome.Pending)
                    3 -> Result.failure(IOException("timeout"))
                    4 -> Result.success(GitHubDevicePollOutcome.SlowDown(8))
                    else -> Result.success(GitHubDevicePollOutcome.Authorized("gho_ok"))
                }
            },
            onAuthorized = { token -> "OK:$token" }
        )
        assertEquals("OK:gho_ok", msg)
        assertEquals(5, attempts.get())

        val fatalMsg = pollGitHubDeviceFlow(
            session = session,
            immediateFirstPoll = true,
            nowProvider = { 8_000_000L },
            sleepFn = {},
            pollFn = { _, _ -> Result.failure(IllegalArgumentException("GitHub 授权失败：bad_verification_code")) },
            onAuthorized = { "UNEXPECTED" }
        )
        assertTrue(fatalMsg.contains("bad_verification_code"))
    }

    @Test
    fun keystoreSecretBoxSupportsSelfHealingAndLogsFailures() {
        val box = srcFile("src/main/java/com/example/globalminusone/data/security/AndroidKeyStoreSecretBox.kt")
        assertTrue(box.contains("recreateKey()"))
        assertTrue(box.contains("deleteEntry(alias)"))
        assertTrue(box.contains("isTerminalKeystoreInvalidation(err)"))
        assertTrue(box.contains("catch (e: IllegalStateException)"))
        assertTrue(box.contains("AppRuntimeLogStore.warn"))

        assertTrue(isTerminalKeystoreInvalidation(KeyPermanentlyInvalidatedException("permanently invalidated")))
        assertTrue(
            isTerminalKeystoreInvalidation(
                RuntimeException("wrapped", KeyPermanentlyInvalidatedException("nested"))
            )
        )
        assertFalse(isTerminalKeystoreInvalidation(UnrecoverableKeyException("transient lookup failure")))
        assertFalse(isTerminalKeystoreInvalidation(InvalidKeyException("generic invalid key")))
        assertFalse(isTerminalKeystoreInvalidation(IOException("transient keystore busy")))
        assertFalse(isTerminalKeystoreInvalidation(IllegalStateException("temporary unavailable")))
    }

    @Test
    fun commandSheetReturnStateRestoresOnlyMatchingSubmenuAndClearsOnExit() {
        val nav = CommandSheetReturnState()
        assertFalse(nav.consumeReturn(CommandSheetSubmenu.THEME_APPEARANCE))

        nav.enterFromCommandSheet(CommandSheetSubmenu.THEME_APPEARANCE)
        assertEquals(CommandSheetSubmenu.THEME_APPEARANCE, nav.pendingSubmenu)
        assertFalse(nav.consumeReturn(CommandSheetSubmenu.ADD_COMPONENT))
        assertEquals(CommandSheetSubmenu.THEME_APPEARANCE, nav.pendingSubmenu)
        assertTrue(nav.consumeReturn(CommandSheetSubmenu.THEME_APPEARANCE))
        assertFalse(nav.consumeReturn(CommandSheetSubmenu.THEME_APPEARANCE))
        assertNull(nav.pendingSubmenu)

        // Adding a card or launching an external picker clears without reopening.
        nav.enterFromCommandSheet(CommandSheetSubmenu.ADD_COMPONENT)
        nav.clearIfMatches(CommandSheetSubmenu.NEW_PAGE)
        assertEquals(CommandSheetSubmenu.ADD_COMPONENT, nav.pendingSubmenu)
        nav.clearIfMatches(CommandSheetSubmenu.ADD_COMPONENT)
        assertFalse(nav.consumeReturn(CommandSheetSubmenu.ADD_COMPONENT))

        // Panel close clears any pending return.
        nav.enterFromCommandSheet(CommandSheetSubmenu.DELETE_PAGE)
        nav.clear()
        assertFalse(nav.consumeReturn(CommandSheetSubmenu.DELETE_PAGE))
    }
}
