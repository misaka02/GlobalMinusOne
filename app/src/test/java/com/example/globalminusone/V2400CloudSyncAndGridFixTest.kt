package com.example.globalminusone

import com.example.globalminusone.data.backup.CloudBackupProvider
import com.example.globalminusone.data.backup.GitHubAuthStore
import com.example.globalminusone.data.backup.GitHubDevicePollOutcome
import com.example.globalminusone.data.backup.GitHubSyncClient
import com.example.globalminusone.data.backup.GitHubUploadOutcome
import com.example.globalminusone.data.backup.GoogleDriveSyncConfig
import com.example.globalminusone.data.backup.WebDavEncryptedArchiveCodec
import com.example.globalminusone.data.backup.formatDriveHttpError
import com.example.globalminusone.data.backup.formatGitHubError
import com.example.globalminusone.data.storage.AppPrefs
import com.example.globalminusone.data.storage.AppPrefsPolicy
import com.example.globalminusone.ui.settings.SettingsSearchIndex
import com.sun.net.httpserver.HttpServer
import java.io.File
import java.net.InetAddress
import java.net.InetSocketAddress
import java.nio.charset.StandardCharsets
import java.util.Base64
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class V2400CloudSyncAndGridFixTest {

    private fun srcFile(relative: String): String {
        val candidates = listOf(File(relative), File("app/$relative"))
        val found = candidates.firstOrNull { it.isFile }
        assertNotNull("Expected source file $relative", found)
        return found!!.readText(Charsets.UTF_8)
    }

    @Test
    fun overlayPortalRendersAboveEditStudioDockAndBelowModalHost() {
        val panel = srcFile("src/main/java/com/example/globalminusone/ui/panel/MinusOnePanel.kt")
        val dockIdx = panel.indexOf("PanelEditStudioDock(")
        val portalIdx = panel.indexOf("PanelOverlayPortalHost(overlayPortal)")
        val modalIdx = panel.indexOf("PanelModalHost(modalHost)")
        assertTrue("Expected PanelEditStudioDock in MinusOnePanel.kt", dockIdx > 0)
        assertTrue("Expected PanelOverlayPortalHost after PanelEditStudioDock", portalIdx > dockIdx)
        assertTrue("Expected PanelModalHost after PanelOverlayPortalHost", modalIdx > portalIdx)

        val gridBar = srcFile("src/main/java/com/example/globalminusone/ui/panel/shell/PanelEditGridStyleBar.kt")
        assertTrue(
            "Grid parameter inspector sheet should use compactFit = true",
            gridBar.contains("compactFit = true")
        )
    }

    @Test
    fun githubSyncPrefsRegisteredAsSecretNeverBackupAndKeystoreAliasesPreserved() {
        assertEquals(AppPrefsPolicy.SECRET_NEVER_BACKUP, AppPrefs.GITHUB_SYNC.policy)
        assertTrue(AppPrefs.allSpecs.contains(AppPrefs.GITHUB_SYNC))
        assertFalse(AppPrefs.backupCompanionSpecs.containsKey(AppPrefs.GITHUB_SYNC.name))

        val webdav = srcFile("src/main/java/com/example/globalminusone/data/backup/WebDavSyncCredentialsStore.kt")
        val gdrive = srcFile("src/main/java/com/example/globalminusone/data/backup/GoogleDriveAuthStore.kt")
        val github = srcFile("src/main/java/com/example/globalminusone/data/backup/GitHubAuthStore.kt")
        assertTrue(webdav.contains("AndroidKeyStoreSecretBox(\"gmo_webdav_sync_secret_v1\""))
        assertTrue(gdrive.contains("AndroidKeyStoreSecretBox(\"gmo_gdrive_sync_secret_v1\""))
        assertTrue(github.contains("AndroidKeyStoreSecretBox(\"gmo_github_sync_secret_v1\""))
    }

    @Test
    fun googleDriveBuiltInClientFallbackAndDiagnostics() {
        val builtInOnly = GoogleDriveSyncConfig(clientId = "", clientSecret = "ignored", refreshToken = "rt")
        assertEquals("default-id", builtInOnly.effectiveClientId("default-id"))
        assertEquals("", builtInOnly.effectiveClientSecret())
        assertTrue(builtInOnly.usesBuiltInClient("default-id"))

        val custom = GoogleDriveSyncConfig(clientId = "custom-id", clientSecret = "sec", refreshToken = "rt")
        assertEquals("custom-id", custom.effectiveClientId("default-id"))
        assertEquals("sec", custom.effectiveClientSecret())
        assertFalse(custom.usesBuiltInClient("default-id"))

        assertTrue(formatDriveHttpError("授权", 400, "invalid_grant").contains("重新一键授权"))
        assertTrue(formatDriveHttpError("授权", 400, "redirect_uri_mismatch").contains("自定义 URI Scheme"))
        assertTrue(formatDriveHttpError("授权", 403, "access_denied").contains("同意屏幕"))
    }

    @Test
    fun githubPathSanitizationEndpointValidationAndSearchCatalog() {
        assertEquals("globalminusone-sync", GitHubAuthStore.sanitizeRepoName("  "))
        assertEquals("globalminusone-sync", GitHubAuthStore.sanitizeRepoName("../evil"))
        assertEquals("my-sync_repo.1", GitHubAuthStore.sanitizeRepoName(" my-sync_repo.1 "))
        assertEquals("snapshots/gmo.enc", GitHubAuthStore.sanitizeSnapshotPath("/../snapshots/./gmo.enc"))
        assertEquals(GitHubAuthStore.DEFAULT_SNAPSHOT_PATH, GitHubAuthStore.sanitizeSnapshotPath("../.."))

        GitHubSyncClient.validateGitHubEndpoint("https://api.github.com/user")
        GitHubSyncClient.validateGitHubEndpoint("https://github.com/login/device/code")
        assertTrue(runCatching { GitHubSyncClient.validateGitHubEndpoint("http://api.github.com/user") }.isFailure)
        assertTrue(runCatching { GitHubSyncClient.validateGitHubEndpoint("https://evil.example/user") }.isFailure)
        assertTrue(formatGitHubError("上传", 409, "").contains("冲突"))
        assertEquals(CloudBackupProvider.GITHUB.displayName, "GitHub")

        val searchHits = SettingsSearchIndex.search("github")
        assertTrue(searchHits.any { it.id == "cfg_github_sync" && it.targetScreen == "CONFIG" })
    }

    @Test
    fun githubDeviceFlowHandlesPendingSlowDownAndAuthorized() = runTest {
        val pollCalls = AtomicInteger(0)
        val server = HttpServer.create(InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), 0)
        server.createContext("/login/device/code") { ex ->
            val resp = """{"device_code":"dev123","user_code":"ABCD-1234","verification_uri":"https://github.com/login/device","expires_in":900,"interval":5}"""
            val bytes = resp.toByteArray(StandardCharsets.UTF_8)
            ex.sendResponseHeaders(200, bytes.size.toLong())
            ex.responseBody.use { it.write(bytes) }
        }
        server.createContext("/login/oauth/access_token") { ex ->
            val resp = when (pollCalls.incrementAndGet()) {
                1 -> """{"error":"authorization_pending"}"""
                2 -> """{"error":"slow_down","interval":10}"""
                else -> """{"access_token":"gho_test_token_123"}"""
            }
            val bytes = resp.toByteArray(StandardCharsets.UTF_8)
            ex.sendResponseHeaders(200, bytes.size.toLong())
            ex.responseBody.use { it.write(bytes) }
        }
        server.start()
        try {
            val base = "http://127.0.0.1:${server.address.port}"
            val code = GitHubSyncClient.requestDeviceCode("Ov23liTest", githubBaseUrl = base).getOrThrow()
            assertEquals("ABCD-1234", code.userCode)
            assertEquals("dev123", code.deviceCode)

            assertEquals(
                GitHubDevicePollOutcome.Pending,
                GitHubSyncClient.pollDeviceAccessToken("Ov23liTest", code.deviceCode, 5, base).getOrThrow()
            )
            assertEquals(
                GitHubDevicePollOutcome.SlowDown(10),
                GitHubSyncClient.pollDeviceAccessToken("Ov23liTest", code.deviceCode, 5, base).getOrThrow()
            )
            assertEquals(
                GitHubDevicePollOutcome.Authorized("gho_test_token_123"),
                GitHubSyncClient.pollDeviceAccessToken("Ov23liTest", code.deviceCode, 10, base).getOrThrow()
            )
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun githubPrivateRepoAutoCreateUploadConflictAndHistoryDownload() = runTest {
        val repoCreated = AtomicBoolean(false)
        val storedBytes = AtomicReference<ByteArray?>(null)
        val storedSha = AtomicReference("")
        val server = HttpServer.create(InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), 0)
        server.createContext("/user/repos") { ex ->
            repoCreated.set(true)
            val bytes = """{"name":"globalminusone-sync","private":true}""".toByteArray(StandardCharsets.UTF_8)
            ex.sendResponseHeaders(201, bytes.size.toLong())
            ex.responseBody.use { it.write(bytes) }
        }
        server.createContext("/repos/misaka02/globalminusone-sync") { ex ->
            val path = ex.requestURI.path
            when {
                path.endsWith("/globalminusone-sync") -> {
                    if (!repoCreated.get()) {
                        ex.sendResponseHeaders(404, -1)
                    } else {
                        val bytes = """{"name":"globalminusone-sync","private":true}""".toByteArray(StandardCharsets.UTF_8)
                        ex.sendResponseHeaders(200, bytes.size.toLong())
                        ex.responseBody.use { it.write(bytes) }
                    }
                }
                path.contains("/contents/") && ex.requestMethod == "GET" -> {
                    val cur = storedBytes.get()
                    val accept = ex.requestHeaders.getFirst("Accept").orEmpty()
                    if (cur == null) {
                        ex.sendResponseHeaders(404, -1)
                    } else if (accept.contains("raw")) {
                        ex.sendResponseHeaders(200, cur.size.toLong())
                        ex.responseBody.use { it.write(cur) }
                    } else {
                        val resp = """{"sha":"${storedSha.get()}","size":${cur.size}}""".toByteArray(StandardCharsets.UTF_8)
                        ex.sendResponseHeaders(200, resp.size.toLong())
                        ex.responseBody.use { it.write(resp) }
                    }
                }
                path.contains("/contents/") && ex.requestMethod == "PUT" -> {
                    val reqBody = ex.requestBody.bufferedReader(StandardCharsets.UTF_8).use { it.readText() }
                    val b64 = Regex("\"content\":\"([^\"]+)\"").find(reqBody)?.groupValues?.get(1).orEmpty()
                    storedBytes.set(Base64.getDecoder().decode(b64))
                    val nextSha = if (storedSha.get().isEmpty()) "sha_v1" else "sha_v2"
                    storedSha.set(nextSha)
                    val resp = """{"content":{"sha":"$nextSha"}}""".toByteArray(StandardCharsets.UTF_8)
                    ex.sendResponseHeaders(200, resp.size.toLong())
                    ex.responseBody.use { it.write(resp) }
                }
                path.endsWith("/commits") -> {
                    val resp = """[{"sha":"abcdef1234567890","commit":{"message":"sync: v1","committer":{"date":"2026-12-14T00:00:00Z"}}}]"""
                        .toByteArray(StandardCharsets.UTF_8)
                    ex.sendResponseHeaders(200, resp.size.toLong())
                    ex.responseBody.use { it.write(resp) }
                }
                else -> ex.sendResponseHeaders(404, -1)
            }
            ex.close()
        }
        server.start()
        try {
            val base = "http://127.0.0.1:${server.address.port}"
            val client = GitHubSyncClient("gho_tok", "misaka02", apiBaseUrl = base)
            val plain = "hello-globalminusone-config".toByteArray(StandardCharsets.UTF_8)
            val encrypted = WebDavEncryptedArchiveCodec.encryptSnapshot(plain, "secret123")

            val first = client.uploadChecked(encrypted, expectedRemoteSha = "").getOrThrow()
            assertTrue(repoCreated.get())
            assertEquals(GitHubUploadOutcome.Success::class, first::class)
            assertEquals("sha_v1", (first as GitHubUploadOutcome.Success).remoteSha)

            val conflict = client.uploadChecked(encrypted, expectedRemoteSha = "stale_sha").getOrThrow()
            assertTrue(conflict is GitHubUploadOutcome.Conflict)

            val commits = client.listHistoryCommits().getOrThrow()
            assertEquals(1, commits.size)
            assertEquals("abcdef1", commits[0].shortSha)

            val (downloaded, _) = client.downloadAtRef("abcdef1234567890").getOrThrow()
            assertArrayEquals(plain, WebDavEncryptedArchiveCodec.decryptSnapshot(downloaded, "secret123"))
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun githubRefusesUploadingToPublicRepository() = runTest {
        val server = HttpServer.create(InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), 0)
        server.createContext("/repos/misaka02/public-repo") { ex ->
            val bytes = """{"name":"public-repo","private":false}""".toByteArray(StandardCharsets.UTF_8)
            ex.sendResponseHeaders(200, bytes.size.toLong())
            ex.responseBody.use { it.write(bytes) }
        }
        server.start()
        try {
            val client = GitHubSyncClient("gho_tok", "misaka02", "public-repo", apiBaseUrl = "http://127.0.0.1:${server.address.port}")
            val res = client.uploadChecked(byteArrayOf(1, 2, 3), expectedRemoteSha = "")
            assertTrue(res.isFailure)
            assertTrue(res.exceptionOrNull()?.message.orEmpty().contains("公开仓库"))
        } finally {
            server.stop(0)
        }
    }
}
