package com.example.globalminusone

import com.example.globalminusone.data.backup.CloudBackupArchiveHelper
import com.example.globalminusone.data.backup.GitHubSyncClient
import com.example.globalminusone.data.backup.GitHubUploadOutcome
import com.example.globalminusone.data.backup.GoogleDriveAuthStore
import com.example.globalminusone.data.backup.GoogleDriveSyncClient
import com.example.globalminusone.data.backup.GoogleOAuthCallbackEvent
import com.sun.net.httpserver.HttpServer
import java.io.File
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class V2410OAuthAndMultiCloudFilesTest {

    @After
    fun tearDown() {
        GoogleDriveAuthStore.resetPendingSessionForTest()
    }

    private fun srcFile(relative: String): String {
        val found = listOf(File(relative), File("app/$relative")).firstOrNull { it.isFile }
        assertNotNull("Expected file $relative", found)
        return found!!.readText(Charsets.UTF_8)
    }

    @Test
    fun googleOAuthUsesSingleSlashCustomUriSchemeAndManifestMatchesSchemeOnly() {
        assertEquals("com.example.globalminusone:/oauth2redirect", GoogleDriveAuthStore.REDIRECT_URI)
        val authUrl = GoogleDriveAuthStore.beginAuthorization("cid.apps.googleusercontent.com", 1_000L).getOrThrow()
        assertTrue(authUrl.contains("redirect_uri=com.example.globalminusone%3A%2Foauth2redirect"))

        val state = authUrl.substringAfter("state=").substringBefore('&').let { URLDecoder.decode(it, "UTF-8") }
        // Wrong path with null host rejected.
        assertFalse(
            GoogleDriveAuthStore.deliverCallbackParameters(
                scheme = GoogleDriveAuthStore.REDIRECT_SCHEME, host = null, code = "c1",
                state = state, error = null, errorDescription = null, nowMs = 2_000L, path = "/wrong"
            )
        )
        // Single-slash URI (host=null, path=/oauth2redirect) accepted.
        assertTrue(
            GoogleDriveAuthStore.deliverCallbackParameters(
                scheme = GoogleDriveAuthStore.REDIRECT_SCHEME, host = null, code = "single_slash_code",
                state = state, error = null, errorDescription = null, nowMs = 2_000L, path = "/oauth2redirect"
            )
        )
        val received = GoogleDriveAuthStore.callbackEvent.value as? GoogleOAuthCallbackEvent.CodeReceived
        assertNotNull(received)
        assertEquals("single_slash_code", received?.code)
        assertEquals("com.example.globalminusone:/oauth2redirect", received?.redirectUri)

        val manifest = srcFile("src/main/AndroidManifest.xml")
        assertTrue(manifest.contains("""<data android:scheme="com.example.globalminusone" />"""))
        assertFalse(manifest.contains("""android:host="oauth2redirect""""))
    }

    @Test
    fun cloudFileNameSanitizationAndCollisionFreeSuggestion() {
        assertEquals("手机主配置.gmo.enc", CloudBackupArchiveHelper.sanitizeCloudFileName("手机主配置"))
        assertEquals("phone-1.gmo.enc", CloudBackupArchiveHelper.sanitizeCloudFileName("phone-1.gmo.enc"))
        assertEquals("foobar.gmo.enc", CloudBackupArchiveHelper.sanitizeCloudFileName("../foo:bar?.gmo.enc"))
        assertEquals(
            GoogleDriveSyncClient.SNAPSHOT_FILE_NAME,
            CloudBackupArchiveHelper.sanitizeCloudFileName("   ...   ")
        )

        val fixedNow = 1_765_700_000_000L
        assertEquals(
            GoogleDriveSyncClient.SNAPSHOT_FILE_NAME,
            CloudBackupArchiveHelper.suggestNewFileName(emptyList(), fixedNow)
        )
        val firstNew = CloudBackupArchiveHelper.suggestNewFileName(listOf("gmo-snapshot-v1.gmo.enc"), fixedNow)
        assertTrue(firstNew.startsWith("backup-") && firstNew.endsWith(".gmo.enc"))
        val secondNew = CloudBackupArchiveHelper.suggestNewFileName(listOf("gmo-snapshot-v1.gmo.enc", firstNew), fixedNow)
        assertFalse(secondNew.equals(firstNew, ignoreCase = true))
    }

    @Test
    fun googleDriveSupportsMultipleFilesNoOverwriteProtectionOverwriteAndDelete() = runTest {
        val files = ConcurrentHashMap<String, Pair<String, ByteArray>>()
        val idSeq = AtomicInteger(0)
        val lastPatchId = AtomicReference("")
        val server = HttpServer.create(InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), 0)
        server.createContext("/drive/v3/files") { ex ->
            val path = ex.requestURI.path
            val query = ex.requestURI.rawQuery.orEmpty()
            when {
                ex.requestMethod == "DELETE" -> {
                    val id = path.substringAfterLast('/')
                    files.remove(id)
                    ex.sendResponseHeaders(204, -1)
                }
                query.contains("alt=media") -> {
                    val id = path.substringAfterLast('/')
                    val data = files[id]?.second ?: ByteArray(0)
                    ex.sendResponseHeaders(200, data.size.toLong())
                    ex.responseBody.use { it.write(data) }
                }
                else -> {
                    val items = files.entries.joinToString(",") { (id, pair) ->
                        """{"id":"$id","name":"${pair.first}","modifiedTime":"2026-12-14T09:00:00Z","size":"${pair.second.size}","md5Checksum":"m_$id"}"""
                    }
                    val resp = """{"files":[$items]}""".toByteArray(StandardCharsets.UTF_8)
                    ex.sendResponseHeaders(200, resp.size.toLong())
                    ex.responseBody.use { it.write(resp) }
                }
            }
            ex.close()
        }
        server.createContext("/upload/drive/v3/files") { ex ->
            val path = ex.requestURI.path
            val body = ex.requestBody.readBytes()
            val id = if (path != "/upload/drive/v3/files") {
                val targetId = path.substringAfterLast('/')
                lastPatchId.set(targetId)
                val oldName = files[targetId]?.first ?: "unknown.gmo.enc"
                files[targetId] = oldName to body
                targetId
            } else {
                val text = body.toString(StandardCharsets.UTF_8)
                val name = Regex("\"name\":\"([^\"]+)\"").find(text)?.groupValues?.get(1).orEmpty()
                val marker = "Content-Type: application/octet-stream\r\n\r\n"
                val start = text.indexOf(marker) + marker.length
                val end = text.indexOf("\r\n--", start)
                val payloadBytes = text.substring(start, end).toByteArray(StandardCharsets.UTF_8)
                val newId = "f_${idSeq.incrementAndGet()}"
                files[newId] = name to payloadBytes
                newId
            }
            val pair = files[id]!!
            val resp = """{"id":"$id","name":"${pair.first}","modifiedTime":"2026-12-14T09:05:00Z","size":"${pair.second.size}"}"""
                .toByteArray(StandardCharsets.UTF_8)
            ex.sendResponseHeaders(200, resp.size.toLong())
            ex.responseBody.use { it.write(resp) }
            ex.close()
        }
        server.start()
        try {
            val base = "http://127.0.0.1:${server.address.port}"
            val client = GoogleDriveSyncClient({ Result.success("tok") }, "$base/drive/v3", "$base/upload/drive/v3")

            val phoneBytes = "phone-v1".toByteArray(StandardCharsets.UTF_8)
            val tabletBytes = "tablet-v1".toByteArray(StandardCharsets.UTF_8)
            client.uploadFile("phone", phoneBytes, overwrite = false).getOrThrow()
            client.uploadFile("tablet", tabletBytes, overwrite = false).getOrThrow()

            val listed = client.listFiles().getOrThrow()
            assertEquals(2, listed.size)
            assertTrue(listed.any { it.name == "phone.gmo.enc" })
            assertTrue(listed.any { it.name == "tablet.gmo.enc" })

            // Non-overwrite mode refuses to clobber existing file.
            val dupRes = client.uploadFile("phone", "phone-v2".toByteArray(StandardCharsets.UTF_8), overwrite = false)
            assertTrue(dupRes.isFailure)
            assertTrue(dupRes.exceptionOrNull()?.message.orEmpty().contains("未覆盖旧文件"))

            // Overwrite mode updates exact file in place.
            val phoneEntry = listed.first { it.name == "phone.gmo.enc" }
            val phoneBytesV2 = "phone-v2".toByteArray(StandardCharsets.UTF_8)
            client.uploadFile(phoneEntry.name, phoneBytesV2, overwrite = true, targetFileId = phoneEntry.remoteId).getOrThrow()
            assertEquals(phoneEntry.remoteId, lastPatchId.get())
            assertEquals(2, client.listFiles().getOrThrow().size)

            // Explicit targetFileId that no longer exists fails instead of silently falling back by name.
            val missingTargetRes = client.uploadFile(
                phoneEntry.name, phoneBytesV2, overwrite = true, targetFileId = "deleted_file_id"
            )
            assertTrue(missingTargetRes.isFailure)
            assertTrue(missingTargetRes.exceptionOrNull()?.message.orEmpty().contains("目标文件已不存在"))

            val (dlBytes, _) = client.downloadFile(phoneEntry).getOrThrow()
            assertArrayEquals(phoneBytesV2, dlBytes)

            val tabletEntry = listed.first { it.name == "tablet.gmo.enc" }
            client.deleteFile(tabletEntry.remoteId).getOrThrow()
            val afterDelete = client.listFiles().getOrThrow()
            assertEquals(1, afterDelete.size)
            assertEquals("phone.gmo.enc", afterDelete[0].name)
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun githubSupportsMultipleFilesNoOverwriteProtectionPerFileHistoryAndDelete() = runTest {
        val repoFiles = ConcurrentHashMap<String, Pair<String, ByteArray>>()
        val shaSeq = AtomicInteger(0)
        val lastCommitsQuery = AtomicReference("")
        val server = HttpServer.create(InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), 0)
        server.createContext("/repos/misaka02/globalminusone-sync") { ex ->
            val path = ex.requestURI.path
            val query = ex.requestURI.rawQuery.orEmpty()
            val relPath = URLDecoder.decode(path.substringAfter("/contents/", ""), "UTF-8")
            when {
                path.endsWith("/globalminusone-sync") -> {
                    val resp = """{"name":"globalminusone-sync","private":true}""".toByteArray(StandardCharsets.UTF_8)
                    ex.sendResponseHeaders(200, resp.size.toLong())
                    ex.responseBody.use { it.write(resp) }
                }
                path.endsWith("/commits") -> {
                    lastCommitsQuery.set(query)
                    val resp = """[{"sha":"1111111aaaaaaa","commit":{"message":"sync: tablet","committer":{"date":"2026-12-14T09:00:00Z"}}}]"""
                        .toByteArray(StandardCharsets.UTF_8)
                    ex.sendResponseHeaders(200, resp.size.toLong())
                    ex.responseBody.use { it.write(resp) }
                }
                path.endsWith("/contents/snapshots") && ex.requestMethod == "GET" -> {
                    val items = repoFiles.entries.joinToString(",") { (filePath, pair) ->
                        val name = filePath.substringAfterLast('/')
                        """{"type":"file","name":"$name","path":"$filePath","sha":"${pair.first}","size":${pair.second.size}}"""
                    }
                    val resp = "[$items]".toByteArray(StandardCharsets.UTF_8)
                    ex.sendResponseHeaders(200, resp.size.toLong())
                    ex.responseBody.use { it.write(resp) }
                }
                path.contains("/contents/") && ex.requestMethod == "GET" -> {
                    val found = repoFiles[relPath]
                    val accept = ex.requestHeaders.getFirst("Accept").orEmpty()
                    if (found == null) {
                        ex.sendResponseHeaders(404, -1)
                    } else if (accept.contains("raw")) {
                        ex.sendResponseHeaders(200, found.second.size.toLong())
                        ex.responseBody.use { it.write(found.second) }
                    } else {
                        val resp = """{"sha":"${found.first}","size":${found.second.size}}""".toByteArray(StandardCharsets.UTF_8)
                        ex.sendResponseHeaders(200, resp.size.toLong())
                        ex.responseBody.use { it.write(resp) }
                    }
                }
                path.contains("/contents/") && ex.requestMethod == "PUT" -> {
                    val body = ex.requestBody.bufferedReader(StandardCharsets.UTF_8).use { it.readText() }
                    val b64 = Regex("\"content\":\"([^\"]+)\"").find(body)?.groupValues?.get(1).orEmpty()
                    val sha = "sha_${shaSeq.incrementAndGet()}"
                    repoFiles[relPath] = sha to Base64.getDecoder().decode(b64)
                    val resp = """{"content":{"sha":"$sha"}}""".toByteArray(StandardCharsets.UTF_8)
                    ex.sendResponseHeaders(200, resp.size.toLong())
                    ex.responseBody.use { it.write(resp) }
                }
                path.contains("/contents/") && ex.requestMethod == "DELETE" -> {
                    repoFiles.remove(relPath)
                    val resp = """{"commit":{"sha":"del_1"}}""".toByteArray(StandardCharsets.UTF_8)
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

            val phonePath = client.resolvePathForFileName("phone")
            val tabletPath = client.resolvePathForFileName("tablet")
            assertEquals("snapshots/phone.gmo.enc", phonePath)
            assertEquals("snapshots/tablet.gmo.enc", tabletPath)

            val p1 = client.uploadChecked("p1".toByteArray(), "", overwrite = false, pathOverride = phonePath).getOrThrow()
            val t1 = client.uploadChecked("t1".toByteArray(), "", overwrite = false, pathOverride = tabletPath).getOrThrow()
            assertTrue(p1 is GitHubUploadOutcome.Success)
            assertTrue(t1 is GitHubUploadOutcome.Success)

            val listed = client.listFiles().getOrThrow()
            assertEquals(2, listed.size)

            // Non-overwrite mode rejects clobbering existing file.
            val dup = client.uploadChecked("p2".toByteArray(), "", overwrite = false, pathOverride = phonePath).getOrThrow()
            assertTrue(dup is GitHubUploadOutcome.Conflict)
            assertTrue((dup as GitHubUploadOutcome.Conflict).reason.contains("未覆盖旧文件"))

            // Overwrite with matching SHA succeeds.
            val pSha = (p1 as GitHubUploadOutcome.Success).remoteSha
            val p2 = client.uploadChecked("p2".toByteArray(), pSha, overwrite = true, pathOverride = phonePath).getOrThrow()
            assertTrue(p2 is GitHubUploadOutcome.Success)

            // Per-file download & history.
            val (dlTablet, _) = client.downloadAtRef(null, tabletPath).getOrThrow()
            assertArrayEquals("t1".toByteArray(), dlTablet)
            val hist = client.listHistoryCommits(10, tabletPath).getOrThrow()
            assertEquals(1, hist.size)
            assertTrue(lastCommitsQuery.get().contains("snapshots%2Ftablet.gmo.enc"))

            // Delete tablet file leaves phone file intact.
            client.deleteFile(tabletPath, (t1 as GitHubUploadOutcome.Success).remoteSha).getOrThrow()
            val remaining = client.listFiles().getOrThrow()
            assertEquals(1, remaining.size)
            assertEquals("phone.gmo.enc", remaining[0].name)
        } finally {
            server.stop(0)
        }
    }
}
