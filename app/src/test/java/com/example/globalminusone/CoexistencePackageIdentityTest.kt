package com.example.globalminusone

import com.example.globalminusone.data.backup.GoogleDriveAuthStore
import com.example.globalminusone.data.backup.GoogleOAuthCallbackEvent
import com.example.globalminusone.data.backup.buildGoogleOAuthRedirectUri
import com.example.globalminusone.data.backup.isGoogleOAuthRedirectRoute
import com.example.globalminusone.screenassistant.ScreenCaptureHub
import com.example.globalminusone.screenassistant.SystemViewCaptureBridge
import com.example.globalminusone.system.accessibility.AccessibilityKeepAliveManager
import com.example.globalminusone.system.update.AppUpdatePolicy
import com.example.globalminusone.xposed.SystemViewCaptureHook
import java.net.URLDecoder
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Behavioral regression tests verifying official production package identity
 * (`com.example.globalminusone`) and symmetric isolation from coexistence `.dev` builds.
 */
class CoexistencePackageIdentityTest {

    @After
    fun tearDown() {
        GoogleDriveAuthStore.resetPendingSessionForTest()
    }

    @Test
    fun productionBuildRestoresOfficialApplicationIdWhileKeepingNamespace() {
        assertEquals("com.example.globalminusone", CoexistencePackageIdentityTest::class.java.`package`?.name)
        assertEquals("com.example.globalminusone", BuildConfig.APPLICATION_ID)
    }

    @Test
    fun oauthRedirectTracksActiveApplicationIdAndRejectsDevSchemeInProductionBuild() {
        assertEquals(BuildConfig.APPLICATION_ID, GoogleDriveAuthStore.REDIRECT_SCHEME)
        assertEquals(
            "${BuildConfig.APPLICATION_ID}:/oauth2redirect",
            GoogleDriveAuthStore.REDIRECT_URI
        )
        assertEquals(
            "com.example.globalminusone.dev:/oauth2redirect",
            buildGoogleOAuthRedirectUri("com.example.globalminusone.dev")
        )

        val authUrl = GoogleDriveAuthStore.beginAuthorization("cid.apps.googleusercontent.com", 10_000L).getOrThrow()
        val state = authUrl.substringAfter("state=").substringBefore('&').let { URLDecoder.decode(it, "UTF-8") }

        // Coexistence .dev scheme must not be accepted by the official production build.
        assertFalse(isGoogleOAuthRedirectRoute("com.example.globalminusone.dev", null, "/oauth2redirect"))
        assertFalse(
            GoogleDriveAuthStore.deliverCallbackParameters(
                scheme = "com.example.globalminusone.dev",
                host = null,
                code = "wrong_app_code",
                state = state,
                error = null,
                errorDescription = null,
                nowMs = 11_000L,
                path = "/oauth2redirect"
            )
        )

        // Matching active production applicationId scheme succeeds cleanly.
        assertTrue(isGoogleOAuthRedirectRoute(BuildConfig.APPLICATION_ID, null, "/oauth2redirect"))
        assertTrue(
            GoogleDriveAuthStore.deliverCallbackParameters(
                scheme = BuildConfig.APPLICATION_ID,
                host = null,
                code = "prod_code",
                state = state,
                error = null,
                errorDescription = null,
                nowMs = 12_000L,
                path = "/oauth2redirect"
            )
        )
        val received = GoogleDriveAuthStore.callbackEvent.value as? GoogleOAuthCallbackEvent.CodeReceived
        assertNotNull(received)
        assertEquals("prod_code", received?.code)
        assertEquals("${BuildConfig.APPLICATION_ID}:/oauth2redirect", received?.redirectUri)
    }

    @Test
    fun appUpdateValidatorRejectsDevApkWhenRunningAsProductionBuild() {
        val sha = "a".repeat(64)
        val cert = AppUpdatePolicy.EXPECTED_SIGNING_CERT_SHA256
        assertEquals(BuildConfig.APPLICATION_ID, AppUpdatePolicy.EXPECTED_PACKAGE_NAME)

        // Accepting matching production APK succeeds.
        AppUpdatePolicy.validateDownloadedApkMetadata(
            actualSha256 = sha,
            expectedSha256 = sha,
            archivePackageName = BuildConfig.APPLICATION_ID,
            archiveVersionCode = 204L,
            currentVersionCode = 203L,
            archiveSignerSha256s = setOf(cert)
        )

        // Coexistence .dev APK must be rejected by default in production build.
        val err = runCatching {
            AppUpdatePolicy.validateDownloadedApkMetadata(
                actualSha256 = sha,
                expectedSha256 = sha,
                archivePackageName = "com.example.globalminusone.dev",
                archiveVersionCode = 204L,
                currentVersionCode = 203L,
                archiveSignerSha256s = setOf(cert)
            )
        }.exceptionOrNull()
        assertNotNull(err)
        assertTrue(err!!.message.orEmpty().contains("应用 ID"))

        // Explicit coexistence expectation still validates .dev APKs cleanly.
        AppUpdatePolicy.validateDownloadedApkMetadata(
            actualSha256 = sha,
            expectedSha256 = sha,
            archivePackageName = "com.example.globalminusone.dev",
            archiveVersionCode = 204L,
            currentVersionCode = 203L,
            archiveSignerSha256s = setOf(cert),
            expectedPackageName = "com.example.globalminusone.dev"
        )
    }

    @Test
    fun xposedBridgeAndHookDescriptorsStaySynchronizedAndDisjointBetweenProdAndDev() {
        assertEquals(SystemViewCaptureHook.DESCRIPTOR, SystemViewCaptureBridge.DESCRIPTOR)
        assertEquals("${BuildConfig.APPLICATION_ID}.xposed.ISystemViewCapture", SystemViewCaptureBridge.DESCRIPTOR)
        assertNotEquals(
            SystemViewCaptureBridge.descriptorForApplicationId("com.example.globalminusone"),
            SystemViewCaptureBridge.descriptorForApplicationId("com.example.globalminusone.dev")
        )
    }

    @Test
    fun screenCaptureAndAccessibilityKeepAliveIsolateDevAndProductionPackages() {
        assertFalse(ScreenCaptureHub.isSafeInspectablePackage(BuildConfig.APPLICATION_ID))
        assertTrue(ScreenCaptureHub.isSafeInspectablePackage("tv.danmaku.bili"))

        val prodFull = AccessibilityKeepAliveManager.buildFullComponentEntry("com.example.globalminusone")
        val devFull = AccessibilityKeepAliveManager.buildFullComponentEntry("com.example.globalminusone.dev")
        val devShort = AccessibilityKeepAliveManager.buildShortComponentEntry("com.example.globalminusone.dev")
        assertEquals("com.example.globalminusone/com.example.globalminusone.service.GlobalAccessibilityService", prodFull)
        assertEquals("com.example.globalminusone.dev/com.example.globalminusone.service.GlobalAccessibilityService", devFull)

        val merged = AccessibilityKeepAliveManager.mergeAccessibilityServiceEntry(prodFull, devFull, devShort)
        assertEquals("$prodFull:$devFull", merged)

        val afterRemoveDev = AccessibilityKeepAliveManager.removeAccessibilityServiceEntry(merged, devFull, devShort)
        assertEquals(prodFull, afterRemoveDev)
    }
}
