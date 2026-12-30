package com.example.globalminusone.system

import com.example.globalminusone.system.update.AppUpdateChannel
import com.example.globalminusone.system.update.AppUpdateManager
import com.example.globalminusone.system.update.AppUpdatePolicy
import com.example.globalminusone.system.update.GITHUB_OFFICIAL_RELEASES_BASE
import com.example.globalminusone.system.update.GitHubReleaseApiClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class OnlineUpdateManifestAndSignaturePolicyTest {

    private val shaA = "a".repeat(64)
    private val shaB = "b".repeat(64)

    @Test
    fun semVerComparisonAndChannelFiltering_excludesOcrAndDrafts() {
        assertTrue(AppUpdatePolicy.isNewerVersion("2.38.0", false, "2.37.1"))
        assertTrue(AppUpdatePolicy.isNewerVersion("2.38.0", false, "2.38.0", currentIsPrerelease = true))
        assertFalse(AppUpdatePolicy.isNewerVersion("2.37.1", false, "2.37.1"))
        assertFalse(AppUpdatePolicy.isNewerVersion("2.36.9", false, "2.37.1"))

        val releasesJson = """
            [
              {
                "tag_name": "ocr-native-arm64-v99",
                "draft": false,
                "prerelease": false,
                "name": "OCR Runtime",
                "assets": [
                  {
                    "name": "GlobalMinusOne-v9.9.9-release-20261213.apk",
                    "state": "uploaded",
                    "size": 4200000,
                    "browser_download_url": "$GITHUB_OFFICIAL_RELEASES_BASE/download/ocr-native-arm64-v99/GlobalMinusOne-v9.9.9-release-20261213.apk"
                  }
                ]
              },
              {
                "tag_name": "pre-v2.39.0",
                "draft": false,
                "prerelease": true,
                "name": "GlobalMinusOne v2.39.0 (Pre-release)",
                "body": "Pre-release notes",
                "assets": [
                  {
                    "name": "GlobalMinusOne-v2.39.0-release-20261213.apk",
                    "state": "uploaded",
                    "size": 4300000,
                    "digest": "sha256:$shaB",
                    "browser_download_url": "$GITHUB_OFFICIAL_RELEASES_BASE/download/pre-v2.39.0/GlobalMinusOne-v2.39.0-release-20261213.apk"
                  },
                  {
                    "name": "SHA256SUMS.txt",
                    "state": "uploaded",
                    "size": 256,
                    "browser_download_url": "$GITHUB_OFFICIAL_RELEASES_BASE/download/pre-v2.39.0/SHA256SUMS.txt"
                  }
                ]
              },
              {
                "tag_name": "v2.38.0",
                "draft": false,
                "prerelease": false,
                "name": "GlobalMinusOne v2.38.0",
                "body": "Release APK `GlobalMinusOne-v2.38.0-release-20261213.apk` SHA-256 `$shaA`",
                "assets": [
                  {
                    "name": "GlobalMinusOne-v2.38.0-release-20261213.apk",
                    "state": "uploaded",
                    "size": 4250000,
                    "browser_download_url": "$GITHUB_OFFICIAL_RELEASES_BASE/download/v2.38.0/GlobalMinusOne-v2.38.0-release-20261213.apk"
                  }
                ]
              }
            ]
        """.trimIndent()

        val stable = AppUpdatePolicy.parseReleasesJson(releasesJson, AppUpdateChannel.STABLE, "2.37.1")
        assertNotNull(stable)
        assertEquals("v2.38.0", stable!!.tagName)
        assertEquals("2.38.0", stable.versionName)
        assertFalse(stable.isPrerelease)
        assertEquals(shaA, stable.expectedSha256)

        val pre = AppUpdatePolicy.parseReleasesJson(releasesJson, AppUpdateChannel.PRERELEASE, "2.37.1")
        assertNotNull(pre)
        assertEquals("pre-v2.39.0", pre!!.tagName)
        assertTrue(pre.isPrerelease)
        assertEquals(shaB, pre.expectedSha256)
        assertTrue(pre.sha256SumsUrl.endsWith("/SHA256SUMS.txt"))

        assertNull(AppUpdatePolicy.parseReleasesJson(releasesJson, AppUpdateChannel.STABLE, "2.38.0"))
    }

    @Test
    fun parseSha256SumsAndNotes_extractsExactAssetHash() {
        val sums = """
            # generated
            $shaA  GlobalMinusOne-v2.38.0-release-20261213.apk
            $shaB *GlobalMinusOne-v2.38.0-debug-20261213.apk
        """.trimIndent()
        assertEquals(shaA, AppUpdatePolicy.parseSha256Sums(sums, "GlobalMinusOne-v2.38.0-release-20261213.apk"))
        assertEquals(shaB, AppUpdatePolicy.parseSha256Sums(sums, "GlobalMinusOne-v2.38.0-debug-20261213.apk"))
        assertNull(AppUpdatePolicy.parseSha256Sums(sums, "other.apk"))
    }

    @Test
    fun validateDownloadedApkMetadata_enforcesAllFourSecurityChecks() {
        val cert = AppUpdatePolicy.EXPECTED_SIGNING_CERT_SHA256
        // Valid passes cleanly
        AppUpdatePolicy.validateDownloadedApkMetadata(
            actualSha256 = shaA,
            expectedSha256 = shaA.uppercase(),
            archivePackageName = AppUpdatePolicy.EXPECTED_PACKAGE_NAME,
            archiveVersionCode = 188L,
            currentVersionCode = 187L,
            archiveSignerSha256s = setOf(cert)
        )

        // 1. Hash mismatch rejected
        assertFailsWithMessage("SHA-256") {
            AppUpdatePolicy.validateDownloadedApkMetadata(shaB, shaA, AppUpdatePolicy.EXPECTED_PACKAGE_NAME, 188L, 187L, setOf(cert))
        }
        // 2. Wrong package rejected
        assertFailsWithMessage("应用 ID") {
            AppUpdatePolicy.validateDownloadedApkMetadata(shaA, shaA, "com.evil.spoof", 188L, 187L, setOf(cert))
        }
        // 3. Downgrade / equal versionCode rejected
        assertFailsWithMessage("版本号") {
            AppUpdatePolicy.validateDownloadedApkMetadata(shaA, shaA, AppUpdatePolicy.EXPECTED_PACKAGE_NAME, 187L, 187L, setOf(cert))
        }
        // 4. Wrong signing certificate rejected
        assertFailsWithMessage("签名证书") {
            AppUpdatePolicy.validateDownloadedApkMetadata(shaA, shaA, AppUpdatePolicy.EXPECTED_PACKAGE_NAME, 188L, 187L, setOf("f".repeat(64)))
        }
    }

    @Test
    fun mirrorProxyNormalizationAndCandidateOrder_requiresHttpsAndFallsBackToOfficial() {
        val official = "$GITHUB_OFFICIAL_RELEASES_BASE/download/v2.38.0/GlobalMinusOne-v2.38.0-release-20261213.apk"
        val urls = AppUpdateManager.buildCandidateDownloadUrls(official, "https://proxy.example.com/")
        assertEquals(2, urls.size)
        assertEquals("https://proxy.example.com/$official", urls[0])
        assertEquals(official, urls[1])

        assertFailsWithMessage("HTTPS") {
            GitHubReleaseApiClient.normalizeMirrorPrefix("http://insecure.example.com")
        }
    }

    @Test
    fun apkAssetVersionMustMatchReleaseTag_andPrereleaseVersionUpgradesToStable() {
        val sha = "a".repeat(64)
        val mismatchedAndMatchingJson = """
            [
              {
                "tag_name": "v2.38.0",
                "prerelease": false,
                "draft": false,
                "name": "v2.38.0",
                "body": "",
                "published_at": "2026-12-13T00:00:00Z",
                "assets": [
                  {
                    "name": "GlobalMinusOne-v2.37.0-release-20261212.apk",
                    "state": "uploaded",
                    "size": 4000000,
                    "digest": "sha256:$sha",
                    "browser_download_url": "$GITHUB_OFFICIAL_RELEASES_BASE/download/v2.38.0/GlobalMinusOne-v2.37.0-release-20261212.apk"
                  },
                  {
                    "name": "GlobalMinusOne-v2.38.0-release-20261213.apk",
                    "state": "uploaded",
                    "size": 4100000,
                    "digest": "sha256:$sha",
                    "browser_download_url": "$GITHUB_OFFICIAL_RELEASES_BASE/download/v2.38.0/GlobalMinusOne-v2.38.0-release-20261213.apk"
                  }
                ]
              }
            ]
        """.trimIndent()
        val release = AppUpdatePolicy.parseReleasesJson(
            mismatchedAndMatchingJson,
            AppUpdateChannel.STABLE,
            currentVersion = "2.38.0-pre1"
        )
        assertNotNull(release)
        assertEquals("GlobalMinusOne-v2.38.0-release-20261213.apk", release?.apkAssetName)
        assertTrue(AppUpdatePolicy.isPrereleaseVersionName("pre-v2.38.0"))
        assertTrue(AppUpdatePolicy.isPrereleaseVersionName("2.38.0-rc1"))
        assertFalse(AppUpdatePolicy.isPrereleaseVersionName("2.38.0"))
    }

    private fun assertFailsWithMessage(expectedSubstring: String, block: () -> Unit) {
        try {
            block()
            fail("Expected exception containing '$expectedSubstring'")
        } catch (e: RuntimeException) {
            assertTrue("Expected '$expectedSubstring' in '${e.message}'", e.message.orEmpty().contains(expectedSubstring))
        }
    }
}
