package com.example.globalminusone

import com.example.globalminusone.browser.ChromeLaunchPlan
import com.example.globalminusone.browser.EmbeddedAppLaunchPlan
import com.example.globalminusone.data.IconClickBehavior
import com.example.globalminusone.data.OverlayLayerStatus
import com.example.globalminusone.data.OverlayWindowLayer
import com.example.globalminusone.data.policy.Android17CompatPolicy
import com.example.globalminusone.screenassistant.NativeOcrStageCommand
import com.example.globalminusone.service.shouldAutoStartOverlayOnBoot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.io.IOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketException

class V2350Wave12AAndroid17CompatTest {

    private fun resolveRepoFile(relativePath: String): File {
        val candidates = listOf(File(relativePath), File("..", relativePath))
        return candidates.firstOrNull { it.exists() }
            ?: error("Cannot locate repo file: $relativePath (cwd=${File(".").absolutePath})")
    }

    @Test
    fun `a17_01 gradle and manifest declare api 37 with local network permission and preserved cleartext contract`() {
        val appGradle = resolveRepoFile("app/build.gradle.kts").readText()
        assertTrue(appGradle.contains("compileSdk = 37"))
        assertTrue(appGradle.contains("targetSdk = 37"))

        val gradleProps = resolveRepoFile("gradle.properties").readText()
        assertTrue(gradleProps.contains("android.suppressUnsupportedCompileSdk=37"))

        val manifest = resolveRepoFile("app/src/main/AndroidManifest.xml").readText()
        assertTrue(manifest.contains("""android:usesCleartextTraffic="true""""))
        assertTrue(manifest.contains("""android:name="android.permission.ACCESS_LOCAL_NETWORK""""))
        assertTrue(manifest.contains("""android:name="rikka.shizuku.ShizukuProvider""""))
    }

    @Test
    fun `a17_02 recreation suppresses direct overlay auto open and pickers preserve state and insets`() {
        assertTrue(
            Android17CompatPolicy.shouldTriggerDirectOverlayOpen(
                isFreshCreate = true,
                isPermissionRequest = false,
                forceSettings = false,
                iconClickBehavior = IconClickBehavior.OPEN_NOS
            )
        )
        assertFalse(
            Android17CompatPolicy.shouldTriggerDirectOverlayOpen(
                isFreshCreate = false,
                isPermissionRequest = false,
                forceSettings = false,
                iconClickBehavior = IconClickBehavior.OPEN_NOS
            )
        )
        assertFalse(
            Android17CompatPolicy.shouldTriggerDirectOverlayOpen(
                isFreshCreate = true,
                isPermissionRequest = true,
                forceSettings = false,
                iconClickBehavior = IconClickBehavior.OPEN_NOS
            )
        )
        assertFalse(
            Android17CompatPolicy.shouldTriggerDirectOverlayOpen(
                isFreshCreate = true,
                isPermissionRequest = false,
                forceSettings = true,
                iconClickBehavior = IconClickBehavior.OPEN_NOS
            )
        )
        assertFalse(
            Android17CompatPolicy.shouldTriggerDirectOverlayOpen(
                isFreshCreate = true,
                isPermissionRequest = false,
                forceSettings = false,
                iconClickBehavior = IconClickBehavior.OPEN_SETTINGS
            )
        )

        val actionPicker = resolveRepoFile("app/src/main/java/com/example/globalminusone/ActionPickerActivity.kt").readText()
        assertTrue(actionPicker.contains("enableEdgeToEdge()"))
        assertTrue(actionPicker.contains("safeDrawingPadding()"))

        val indexedList = resolveRepoFile("app/src/main/java/com/example/globalminusone/ui/panel/cards/IndexedSelectionList.kt").readText()
        assertTrue(indexedList.contains("rememberSaveable"))

        val widgetPicker = resolveRepoFile("app/src/main/java/com/example/globalminusone/WidgetPickerActivity.kt").readText()
        assertTrue(widgetPicker.contains("rememberSaveable"))

        val fileAccess = resolveRepoFile("app/src/main/java/com/example/globalminusone/FileAccessActivity.kt").readText()
        assertTrue(fileAccess.contains("if (isFinishing && !completed && intent.action == ACTION_PICK_BROWSER_UPLOAD)"))

        val mainActivity = resolveRepoFile("app/src/main/java/com/example/globalminusone/MainActivity.kt").readText()
        assertTrue(mainActivity.contains("override fun onSaveInstanceState(outState: Bundle)"))

        val shareActivity = resolveRepoFile("app/src/main/java/com/example/globalminusone/ShareToStashActivity.kt").readText()
        assertTrue(shareActivity.contains("override fun onSaveInstanceState(outState: Bundle)"))
    }

    @Test
    fun `a17_03 lan host classification and webdav and browser error messages surface api 37 guidance`() {
        assertTrue(Android17CompatPolicy.isLanLocalNetworkHost("192.168.1.5"))
        assertTrue(Android17CompatPolicy.isLanLocalNetworkHost("10.0.0.2"))
        assertTrue(Android17CompatPolicy.isLanLocalNetworkHost("172.16.0.1"))
        assertTrue(Android17CompatPolicy.isLanLocalNetworkHost("169.254.1.2"))
        assertTrue(Android17CompatPolicy.isLanLocalNetworkHost("[fe80::1%wlan0]"))
        assertTrue(Android17CompatPolicy.isLanLocalNetworkHost("[fd00::1]"))
        assertTrue(Android17CompatPolicy.isLanLocalNetworkHost("nas.local"))

        assertFalse(Android17CompatPolicy.isLanLocalNetworkHost("localhost"))
        assertFalse(Android17CompatPolicy.isLanLocalNetworkHost("127.0.0.1"))
        assertFalse(Android17CompatPolicy.isLanLocalNetworkHost("[::1]"))
        assertFalse(Android17CompatPolicy.isLanLocalNetworkHost("dav.jianguoyun.com"))
        assertFalse(Android17CompatPolicy.isLanLocalNetworkHost("8.8.8.8"))

        val lanErrors = listOf(
            ConnectException("failed to connect"),
            SocketException("Permission denied (EPERM)"),
            NoRouteToHostException("No route to host"),
            IOException("local network blocked")
        )
        lanErrors.forEach { err ->
            val msg37 = Android17CompatPolicy.formatWebDavIoFailure(37, "192.168.1.5", err)
            assertTrue("Expected API 37 hint for $err, got: $msg37", msg37.contains("访问本地网络"))
        }

        val msg36 = Android17CompatPolicy.formatWebDavIoFailure(36, "192.168.1.5", ConnectException("refused"))
        assertFalse(msg36.contains("访问本地网络"))
        val msgPublic = Android17CompatPolicy.formatWebDavIoFailure(37, "dav.jianguoyun.com", ConnectException("refused"))
        assertFalse(msgPublic.contains("访问本地网络"))
        val msgLoopback = Android17CompatPolicy.formatWebDavIoFailure(37, "127.0.0.1", ConnectException("refused"))
        assertFalse(msgLoopback.contains("访问本地网络"))

        val browserLan = Android17CompatPolicy.formatBrowserMainFrameError(37, "http://192.168.1.1:8080/admin", -6, "net::ERR_CONNECTION_REFUSED")
        assertTrue(browserLan.contains("访问本地网络"))
        val browser36 = Android17CompatPolicy.formatBrowserMainFrameError(36, "http://192.168.1.1:8080/admin", -6, "net::ERR_CONNECTION_REFUSED")
        assertFalse(browser36.contains("访问本地网络"))
        val browserPublic = Android17CompatPolicy.formatBrowserMainFrameError(37, "https://example.com", -2, "net::ERR_NAME_NOT_RESOLVED")
        assertFalse(browserPublic.contains("访问本地网络"))
    }

    @Test
    fun `a17_04 overlay aapm status chrome embedded plans and large screen forced resizability policy`() {
        val status = OverlayLayerStatus(
            requestedAccessibilityLayer = true,
            accessibilityConnected = true,
            panelLayer = OverlayWindowLayer.APPLICATION,
            triggerLayer = OverlayWindowLayer.APPLICATION,
            lastError = "BadTokenException: denied",
            advancedProtectionActive = true
        )
        val summary = status.summaryText()
        assertTrue(summary.contains("高级保护模式"))
        assertTrue(summary.contains("BadTokenException"))

        ChromeLaunchPlan.requireBrowser(37, 130, 4, true, true)
        assertEquals(0x18800000, EmbeddedAppLaunchPlan.flags(37, 0, 0, true, true))
        listOf(30, 38).forEach { badSdk ->
            try {
                ChromeLaunchPlan.requireBrowser(badSdk, 130, 4, true, true)
                fail("Expected SDK $badSdk rejection")
            } catch (_: IllegalStateException) {
            }
            try {
                EmbeddedAppLaunchPlan.flags(badSdk, 0, 0, true, true)
                fail("Expected SDK $badSdk rejection")
            } catch (_: IllegalStateException) {
            }
        }

        assertTrue(Android17CompatPolicy.isSystemForcedResizableOnLargeScreen(hostSdk = 37, targetSdk = 36, smallestWidthDp = 600))
        assertTrue(Android17CompatPolicy.isSystemForcedResizableOnLargeScreen(hostSdk = 37, targetSdk = 37, smallestWidthDp = 840))
        assertFalse(Android17CompatPolicy.isSystemForcedResizableOnLargeScreen(hostSdk = 36, targetSdk = 37, smallestWidthDp = 600))
        assertFalse(Android17CompatPolicy.isSystemForcedResizableOnLargeScreen(hostSdk = 37, targetSdk = 35, smallestWidthDp = 600))
        assertFalse(Android17CompatPolicy.isSystemForcedResizableOnLargeScreen(hostSdk = 37, targetSdk = 37, smallestWidthDp = 599))
        assertFalse(Android17CompatPolicy.isSystemForcedResizableOnLargeScreen(hostSdk = 37, targetSdk = 37, smallestWidthDp = 840, isGame = true))
    }

    @Test
    fun `a17_05 widget size sanitization clamps extreme dp values and host catches remoteviews illegal argument`() {
        assertEquals(300f to 180f, Android17CompatPolicy.sanitizeWidgetReportedSizeDp(600, 360, 2.0f))
        assertEquals(1600f to 1600f, Android17CompatPolicy.sanitizeWidgetReportedSizeDp(40_000, 30_000, 2.0f))
        assertNull(Android17CompatPolicy.sanitizeWidgetReportedSizeDp(0, 200, 2.0f))
        assertNull(Android17CompatPolicy.sanitizeWidgetReportedSizeDp(200, 0, 2.0f))
        assertNull(Android17CompatPolicy.sanitizeWidgetReportedSizeDp(200, 200, 0f))
        assertNull(Android17CompatPolicy.sanitizeWidgetReportedSizeDp(200, 200, Float.NaN))
        assertNull(Android17CompatPolicy.sanitizeWidgetReportedSizeDp(200, 200, Float.POSITIVE_INFINITY))

        val widgetHostSrc = resolveRepoFile("app/src/main/java/com/example/globalminusone/service/WidgetHostManager.kt").readText()
        assertTrue(widgetHostSrc.contains("catch (e: IllegalArgumentException)"))
        assertTrue(widgetHostSrc.contains("WIDGET_REMOTEVIEWS_LIMIT"))
    }

    @Test
    fun `a17_06 audio preview background boundary and boot overlay permission contract`() {
        assertNull(Android17CompatPolicy.resolveAudioPreviewVisibilityError(37, windowVisible = true))
        val hidden37 = Android17CompatPolicy.resolveAudioPreviewVisibilityError(37, windowVisible = false)
        assertNotNull(hidden37)
        assertTrue(hidden37!!.contains("Android 17"))
        val hidden36 = Android17CompatPolicy.resolveAudioPreviewVisibilityError(36, windowVisible = false)
        assertNotNull(hidden36)
        assertFalse(hidden36!!.contains("Android 17"))

        assertTrue(Android17CompatPolicy.formatAudioFocusDeniedMessage(37).contains("Android 17"))
        assertFalse(Android17CompatPolicy.formatAudioFocusDeniedMessage(36).contains("Android 17"))

        assertTrue(shouldAutoStartOverlayOnBoot(serviceEnabled = true, autoStartOnBoot = true, canDrawOverlays = true, configDegraded = false))
        assertFalse(shouldAutoStartOverlayOnBoot(serviceEnabled = true, autoStartOnBoot = true, canDrawOverlays = false, configDegraded = false))
        assertFalse(shouldAutoStartOverlayOnBoot(serviceEnabled = false, autoStartOnBoot = true, canDrawOverlays = true, configDegraded = false))
        assertFalse(shouldAutoStartOverlayOnBoot(serviceEnabled = true, autoStartOnBoot = false, canDrawOverlays = true, configDegraded = false))
        assertFalse(shouldAutoStartOverlayOnBoot(serviceEnabled = true, autoStartOnBoot = true, canDrawOverlays = true, configDegraded = true))
    }

    @Test
    fun `a17_07 main sources have zero reflective field writes or jni load and native ocr assets are read-only`() {
        val mainRoot = resolveRepoFile("app/src/main/java")
        val reflectionFieldRef = Regex("""\bgetDeclaredField\s*\(|\bgetField\s*\(|\bjava\.lang\.reflect\.Field\b|\bfinal\s+Field\b|\bField\s+\w+""")
        val fieldWritePattern = Regex("""\b(setInt|setBoolean|setLong|setFloat|setDouble|setByte|setShort|setChar)\s*\(|getDeclaredField\s*\(\s*"modifiers"\s*\)|(?:f|field|packageInfo)\s*\.\s*set\s*\(""")
        val systemLoadPattern = Regex("""System\s*\.\s*load(?:Library)?\s*\(""")

        val violations = mutableListOf<String>()
        mainRoot.walkTopDown()
            .filter { it.isFile && (it.extension == "kt" || it.extension == "java") }
            .forEach { file ->
                val text = file.readText()
                if (systemLoadPattern.containsMatchIn(text)) {
                    violations += "${file.name}: uses System.load/System.loadLibrary"
                }
                if (reflectionFieldRef.containsMatchIn(text) && fieldWritePattern.containsMatchIn(text)) {
                    violations += "${file.name}: potential reflective Field write"
                }
            }
        assertTrue("Runtime security audit violations: $violations", violations.isEmpty())

        val cmd = NativeOcrStageCommand.buildStageCommand(
            execPath = "/data/user/0/pkg/files/gmo-ocr",
            ortPath = "/data/user/0/pkg/files/libort.so",
            execSha256 = "a".repeat(64),
            ortSha256 = "b".repeat(64),
            stamp = "v2:test"
        )
        assertTrue(cmd.contains("chmod 0700"))
        assertTrue(cmd.contains("chmod 0500"))

        val shizukuSrc = resolveRepoFile("app/src/main/java/com/example/globalminusone/screenassistant/ShizukuPrivilegedService.java").readText()
        assertTrue(shizukuSrc.contains("target.setWritable(false, false);"))
    }
}
