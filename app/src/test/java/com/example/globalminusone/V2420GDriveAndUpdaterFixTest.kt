package com.example.globalminusone

import com.example.globalminusone.data.backup.GoogleDriveAuthStore
import com.example.globalminusone.data.backup.GoogleOAuthCallbackEvent
import com.example.globalminusone.data.backup.PendingGoogleOAuthSession
import com.example.globalminusone.data.backup.decodePendingGoogleOAuthSession
import com.example.globalminusone.data.backup.encodePendingGoogleOAuthSession
import com.example.globalminusone.data.backup.isGoogleOAuthRedirectRoute
import com.example.globalminusone.system.update.AppUpdateChannel
import com.example.globalminusone.system.update.AppUpdateManager
import com.example.globalminusone.system.update.AppUpdatePolicy
import com.example.globalminusone.system.update.GITHUB_OFFICIAL_RELEASES_BASE
import com.example.globalminusone.system.update.GITHUB_REPO_API_BASE
import com.example.globalminusone.system.update.GitHubHttpClient
import com.example.globalminusone.system.update.GitHubHttpException
import com.example.globalminusone.system.update.GitHubHttpResponse
import com.example.globalminusone.system.update.GitHubReleaseApiClient
import com.example.globalminusone.system.update.fetchReleaseWithFallback
import com.example.globalminusone.system.update.resolveEffectiveSignerSha256s
import java.io.File
import java.nio.charset.StandardCharsets
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class V2420GDriveAndUpdaterFixTest {

    private val shaRel = "1".repeat(64)
    private val shaDbg = "2".repeat(64)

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
    fun parseAtomReleasesXml_respectsChannelExcludesOcrAndSortsDescending() {
        val atomXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <feed xmlns="http://www.w3.org/2005/Atom">
              <entry>
                <id>tag:github.com,2008:Repository/1/ocr-native-arm64-v99</id>
                <updated>2026-12-14T02:00:00Z</updated>
                <link rel="alternate" type="text/html" href="$GITHUB_OFFICIAL_RELEASES_BASE/tag/ocr-native-arm64-v99"/>
                <title>OCR Model</title>
                <content type="html">&lt;p&gt;OCR&lt;/p&gt;</content>
              </entry>
              <entry>
                <id>tag:github.com,2008:Repository/1/v2.41.0</id>
                <updated>2026-12-13T10:00:00Z</updated>
                <link rel="alternate" type="text/html" href="$GITHUB_OFFICIAL_RELEASES_BASE/tag/v2.41.0"/>
                <title>GlobalMinusOne v2.41.0</title>
                <content type="html">&lt;p&gt;Stable &amp;amp; clean&lt;/p&gt;</content>
              </entry>
              <entry>
                <id>tag:github.com,2008:Repository/1/pre-v2.42.0</id>
                <updated>2026-12-14T03:00:00Z</updated>
                <link rel="alternate" type="text/html" href="$GITHUB_OFFICIAL_RELEASES_BASE/tag/pre-v2.42.0"/>
                <title>GlobalMinusOne v2.42.0 (Pre-release)</title>
                <content type="html">&lt;h2&gt;Fix&lt;/h2&gt;&lt;p&gt;Updater &amp;amp; Drive&lt;/p&gt;</content>
              </entry>
            </feed>
        """.trimIndent()

        val stableList = AppUpdatePolicy.parseAtomReleasesXml(atomXml, AppUpdateChannel.STABLE, "2.40.0")
        assertEquals(1, stableList.size)
        assertEquals("v2.41.0", stableList[0].tagName)
        assertFalse(stableList[0].isPrerelease)
        assertEquals("Stable & clean", stableList[0].notes)

        val preList = AppUpdatePolicy.parseAtomReleasesXml(atomXml, AppUpdateChannel.PRERELEASE, "2.40.0")
        assertEquals(2, preList.size)
        assertEquals("pre-v2.42.0", preList[0].tagName)
        assertEquals("v2.41.0", preList[1].tagName)
        assertTrue(preList[0].notes.contains("Updater & Drive"))

        assertTrue(AppUpdatePolicy.parseAtomReleasesXml(atomXml, AppUpdateChannel.PRERELEASE, "2.42.0").isEmpty())

        var rejectedHtml = false
        try {
            AppUpdatePolicy.parseAtomReleasesXml("<html><body>502 Bad Gateway</body></html>", AppUpdateChannel.STABLE, "2.40.0")
        } catch (_: IllegalArgumentException) {
            rejectedHtml = true
        }
        assertTrue("Expected non-Atom HTML proxy page to be rejected", rejectedHtml)
    }

    @Test
    fun findOfficialApkAndSha_supportsSumsAndReleaseNotesFallback() {
        val sums = """
            $shaDbg  GlobalMinusOne-v2.42.0-debug-20261214.apk
            $shaRel  GlobalMinusOne-v2.42.0-release-20261214.apk
        """.trimIndent()
        val fromSums = AppUpdatePolicy.findOfficialApkAndSha("2.42.0", sumsText = sums)
        assertEquals("GlobalMinusOne-v2.42.0-release-20261214.apk" to shaRel, fromSums)

        // Legacy release without SHA256SUMS.txt falls back to release notes.
        val legacyNotes = "Release APK: GlobalMinusOne-v2.32.0-release-20261207.apk\nSHA-256: $shaRel"
        val fromNotes = AppUpdatePolicy.findOfficialApkAndSha("2.32.0", sumsText = null, notes = legacyNotes)
        assertEquals("GlobalMinusOne-v2.32.0-release-20261207.apk" to shaRel, fromNotes)

        // Wrong version in sums is rejected.
        assertNull(AppUpdatePolicy.findOfficialApkAndSha("2.43.0", sumsText = sums))
    }

    @Test
    fun fetchReleaseWithFallback_recoversFromApi403ViaAtomAndMirrorAndPassesAuthOnlyToApi() {
        val seenUrls = mutableListOf<String>()
        val seenAuths = mutableListOf<Pair<String, String?>>()
        val atomXml = """
            <feed xmlns="http://www.w3.org/2005/Atom">
              <entry>
                <link rel="alternate" type="text/html" href="$GITHUB_OFFICIAL_RELEASES_BASE/tag/pre-v2.42.0"/>
                <updated>2026-12-14T04:00:00Z</updated>
                <title>GlobalMinusOne v2.42.0</title>
                <content type="html">&lt;p&gt;Fix notes&lt;/p&gt;</content>
              </entry>
            </feed>
        """.trimIndent()
        val sumsText = "$shaRel  GlobalMinusOne-v2.42.0-release-20261214.apk\n"

        val fakeHttp = object : GitHubHttpClient {
            override fun get(url: String, accept: String?, maxBytes: Int): GitHubHttpResponse {
                seenUrls.add(url)
                return when {
                    url.endsWith("releases.atom") -> GitHubHttpResponse(200, atomXml.toByteArray(StandardCharsets.UTF_8))
                    url.endsWith("SHA256SUMS.txt") -> GitHubHttpResponse(200, sumsText.toByteArray(StandardCharsets.UTF_8))
                    else -> throw GitHubHttpException(404, "HTTP 404")
                }
            }

            override fun getWithAuth(
                url: String,
                accept: String?,
                maxBytes: Int,
                authorizationHeader: String?
            ): GitHubHttpResponse {
                seenAuths.add(url to authorizationHeader)
                if (url.startsWith(GITHUB_REPO_API_BASE)) {
                    throw GitHubHttpException(403, "GitHub API 触发频率限制（HTTP 403）")
                }
                return get(url, accept, maxBytes)
            }
        }

        val release = fetchReleaseWithFallback(
            channel = AppUpdateChannel.PRERELEASE,
            currentVersion = "2.41.0",
            currentIsPrerelease = false,
            mirrorPrefix = "https://mirror.example.com",
            http = fakeHttp,
            authHeader = "Bearer gho_test_token"
        )
        assertNotNull(release)
        assertEquals("pre-v2.42.0", release!!.tagName)
        assertEquals("GlobalMinusOne-v2.42.0-release-20261214.apk", release.apkAssetName)
        assertEquals(shaRel, release.expectedSha256)
        assertEquals(0L, release.apkSizeBytes)
        assertTrue(seenAuths.single().first.startsWith(GITHUB_REPO_API_BASE))
        assertEquals("Bearer gho_test_token", seenAuths.single().second)
        assertTrue(seenUrls.first().startsWith("https://mirror.example.com/$GITHUB_OFFICIAL_RELEASES_BASE.atom"))
    }

    @Test
    fun resolveEffectiveSignerSha256s_fallsBackToLegacyWhenSigningInfoNullOrEmpty() {
        val certBytes = "mock-signing-cert".toByteArray(StandardCharsets.UTF_8)
        val expectedSha = GitHubReleaseApiClient.sha256Hex(certBytes)
        assertEquals(setOf(expectedSha), resolveEffectiveSignerSha256s(null, listOf(certBytes)))
        assertEquals(setOf(expectedSha), resolveEffectiveSignerSha256s(emptyList(), listOf(certBytes)))

        val modernBytes = "modern-cert".toByteArray(StandardCharsets.UTF_8)
        val modernSha = GitHubReleaseApiClient.sha256Hex(modernBytes)
        assertEquals(setOf(modernSha), resolveEffectiveSignerSha256s(listOf(modernBytes), listOf(certBytes)))
    }

    @Test
    fun pendingGoogleOAuthSessionCodec_roundTripsAndRejectsMalformedInput() {
        val session = PendingGoogleOAuthSession(
            state = "state_abc_123",
            codeVerifier = "verifier_xyz_456",
            clientId = "cid.apps.googleusercontent.com",
            redirectUri = GoogleDriveAuthStore.REDIRECT_URI,
            createdAtMs = 1_765_700_000_000L
        )
        val encoded = encodePendingGoogleOAuthSession(session)
        assertEquals(session, decodePendingGoogleOAuthSession(encoded))
        assertNull(decodePendingGoogleOAuthSession("only\ntwo\nlines"))
        assertNull(decodePendingGoogleOAuthSession("a\nb\nc\nd\nnot_a_long"))
        assertNull(decodePendingGoogleOAuthSession("\nb\nc\nd\n1000"))
    }

    @Test
    fun missingPendingSessionOnValidOAuthRoute_emitsExplicitFailedEventInsteadOfSilentDrop() {
        GoogleDriveAuthStore.resetPendingSessionForTest()
        assertTrue(isGoogleOAuthRedirectRoute(GoogleDriveAuthStore.REDIRECT_SCHEME, null, GoogleDriveAuthStore.REDIRECT_PATH))
        assertFalse(isGoogleOAuthRedirectRoute("https", "evil.example", "/oauth2redirect"))

        val handled = GoogleDriveAuthStore.deliverCallbackParameters(
            scheme = GoogleDriveAuthStore.REDIRECT_SCHEME,
            host = null,
            code = "auth_code_after_kill",
            state = "any_state",
            error = null,
            errorDescription = null,
            nowMs = 5_000L,
            path = GoogleDriveAuthStore.REDIRECT_PATH
        )
        assertFalse(handled)
        val failed = GoogleDriveAuthStore.callbackEvent.value as? GoogleOAuthCallbackEvent.Failed
        assertNotNull("Expected visible Failed event when session missing", failed)
        assertTrue(failed!!.reason.contains("失效") || failed.reason.contains("回收"))
    }

    @Test
    fun redirectActivityAndArchiveFlags_guardContractsStayIntact() {
        val redirectSrc = srcFile("src/main/java/com/example/globalminusone/OAuthRedirectActivity.kt")
        assertTrue(redirectSrc.contains("""putExtra("open_screen", "CONFIG")"""))
        assertTrue(redirectSrc.contains("context = this"))

        val updaterSrc = srcFile("src/main/java/com/example/globalminusone/system/update/AppUpdateManager.kt")
        assertTrue(updaterSrc.contains("PackageManager.GET_SIGNING_CERTIFICATES or PackageManager.GET_SIGNATURES"))
        assertEquals(2L * 60L * 60L * 1000L, AppUpdateManager.STALE_APK_MIN_AGE_MS)
    }
}
