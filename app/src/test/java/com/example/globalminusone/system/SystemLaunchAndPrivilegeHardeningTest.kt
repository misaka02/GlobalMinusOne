package com.example.globalminusone.system

import android.content.ComponentName
import android.content.Context
import android.content.ContextWrapper
import android.content.ServiceConnection
import android.content.pm.ActivityInfo
import android.content.pm.ResolveInfo
import android.os.Binder
import android.os.IBinder
import com.example.globalminusone.AppOverlayHostBridge
import com.example.globalminusone.core.ports.ActivityEntryRequests
import com.example.globalminusone.core.ports.ActivityEntryRequestsOwner
import com.example.globalminusone.core.ports.PhotoCubePickerRequest
import com.example.globalminusone.core.ports.WidgetPickerRequest
import com.example.globalminusone.data.QuickActionItem
import com.example.globalminusone.data.diagnostics.AppRuntimeLogStore
import com.example.globalminusone.data.diagnostics.RuntimeLogCategory
import com.example.globalminusone.data.policy.BreenoSystemProtocol
import com.example.globalminusone.data.policy.BreenoTilePolicy
import com.example.globalminusone.data.policy.ShellExecutionMode
import com.example.globalminusone.data.policy.decodeEditableText
import com.example.globalminusone.system.accessibility.AccessibilityKeepAliveManager
import com.example.globalminusone.system.launch.AppCatalogIconCache
import com.example.globalminusone.system.launch.ParsedQuickActionUri
import com.example.globalminusone.system.launch.QuickActionIntentGuard
import com.example.globalminusone.system.launch.ScreenToolKind
import com.example.globalminusone.system.launch.ScreenToolPreflightDecision
import com.example.globalminusone.system.launch.evaluateScreenToolPreflight
import com.example.globalminusone.system.privilege.AppShellExecutor
import com.example.globalminusone.system.privilege.PrivilegeAction
import com.example.globalminusone.system.privilege.RootCommandResult
import com.example.globalminusone.system.privilege.RootExecutor
import com.example.globalminusone.system.privilege.RootProcessOutcome
import com.example.globalminusone.system.privilege.RootReadRequest
import com.example.globalminusone.system.privilege.RootStatus
import com.example.globalminusone.system.privilege.ShellExecutionStatus
import com.example.globalminusone.system.privilege.ShizukuReplyParcelReader
import com.example.globalminusone.system.privilege.ShizukuUserServiceClient
import com.example.globalminusone.system.privilege.UserRootSession
import com.example.globalminusone.system.privilege.evaluateRootTransportPayload
import com.example.globalminusone.system.privilege.parseShizukuRadioReply
import com.example.globalminusone.system.privilege.parseShizukuShellReply
import com.example.globalminusone.system.update.AppUpdateChannel
import com.example.globalminusone.system.update.AppUpdateManager
import com.example.globalminusone.system.update.AppUpdateRelease
import com.example.globalminusone.system.update.GITHUB_OFFICIAL_RELEASES_BASE
import com.example.globalminusone.system.update.GITHUB_REPO_API_BASE
import com.example.globalminusone.system.update.GitHubHttpClient
import com.example.globalminusone.system.update.GitHubHttpResponse
import com.example.globalminusone.system.update.fetchReleaseWithFallback
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.net.URLEncoder
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

class SystemLaunchAndPrivilegeHardeningTest {

    @Before
    fun setUp() {
        AppRuntimeLogStore.clearLogs()
        SystemDiagnostics.resetThrottleForTests()
        UserRootSession.resetForTests()
        AppCatalogIconCache.invalidateInstalledAppList()
    }

    @After
    fun tearDown() {
        UserRootSession.resetForTests()
        AppCatalogIconCache.invalidateInstalledAppList()
        AppRuntimeLogStore.clearLogs()
        SystemDiagnostics.resetThrottleForTests()
    }

    private class FakeHostContext(
        private val pkg: String = "com.example.globalminusone.dev",
        private val requests: ActivityEntryRequests? = null
    ) : ContextWrapper(null) {
        override fun getApplicationContext(): Context = if (requests != null) {
            OwnerAppContext(pkg, requests)
        } else {
            this
        }

        override fun getPackageName(): String = pkg
    }

    private class OwnerAppContext(
        private val pkg: String,
        override val activityEntryRequests: ActivityEntryRequests
    ) : ContextWrapper(null), ActivityEntryRequestsOwner {
        override fun getApplicationContext(): Context = this
        override fun getPackageName(): String = pkg
    }

    @Test
    fun launcherHelpers_rejectBlankMalformedPackagesAndUnsafeSearchUrls() {
        assertNull(AppAndIntentLauncher.normalizeLaunchPackageName(""))
        assertNull(AppAndIntentLauncher.normalizeLaunchPackageName("   "))
        assertNull(AppAndIntentLauncher.normalizeLaunchPackageName("com.bad pkg"))
        assertNull(AppAndIntentLauncher.normalizeLaunchPackageName("com.bad\npkg"))
        assertNull(AppAndIntentLauncher.normalizeLaunchPackageName("com.bad/pkg"))
        assertNull(AppAndIntentLauncher.normalizeLaunchPackageName("com.bad\\pkg"))
        assertEquals("com.example.app", AppAndIntentLauncher.normalizeLaunchPackageName("  com.example.app  "))

        val encoder: (String) -> String = { URLEncoder.encode(it, "UTF-8") }
        assertNull(AppAndIntentLauncher.buildSafeSearchUrl("https://example.com/s?q=%s", "   ", encoder))
        assertNull(AppAndIntentLauncher.buildSafeSearchUrl("javascript:alert(%s)", "hello", encoder))
        assertNull(AppAndIntentLauncher.buildSafeSearchUrl("file:///etc/%s", "passwd", encoder))
        assertNull(AppAndIntentLauncher.buildSafeSearchUrl("content://com.example/files/%s", "a", encoder))
        assertNull(AppAndIntentLauncher.buildSafeSearchUrl("https://example.com/\n%s", "hello", encoder))
        assertEquals(
            "https://example.com/s?q=hello+world",
            AppAndIntentLauncher.buildSafeSearchUrl(" https://example.com/s?q=%s ", " hello world ", encoder)
        )
        assertEquals(
            "https://example.com/s?q=kotlin",
            AppAndIntentLauncher.buildSafeSearchUrl("https://example.com/s?q=", "kotlin", encoder)
        )
    }

    @Test
    fun quickActionGuardAndShortcutPolicy_blockDirtyAndEmptyUris() {
        listOf(
            "",
            "   ",
            "action:",
            "action:   ",
            "category:",
            "intent:   ",
            "file:///etc/hosts",
            "JAVASCRIPT:alert(1)",
            "vbscript:foo",
            "data:text/html,hi",
            "blob:https://example.com/1",
            "https://example.com/\r\nX-Injected: 1"
        ).forEach { bad ->
            assertNotNull("Expected rejection for: $bad", QuickActionIntentGuard.validateUriScheme(bad))
        }

        assertNull(QuickActionIntentGuard.validateUriScheme("https://example.com/path"))
        assertNull(QuickActionIntentGuard.validateUriScheme("action:android.settings.WIFI_SETTINGS"))
        assertNull(QuickActionIntentGuard.validateUriScheme("intent:#Intent;package=com.demo;end"))

        assertNull(ShortcutDiscoveryPolicy.parseAppShortcutUri(""))
        assertNull(ShortcutDiscoveryPolicy.parseAppShortcutUri("appshortcut:///id"))
        assertNull(ShortcutDiscoveryPolicy.parseAppShortcutUri("appshortcut://com.demo/"))
        assertNull(ShortcutDiscoveryPolicy.parseAppShortcutUri("appshortcut://com.bad pkg/id"))
        assertNull(ShortcutDiscoveryPolicy.parseAppShortcutUri("appshortcut://com.demo/id\nbad"))
        assertEquals(
            "com.demo" to "sc_1",
            ShortcutDiscoveryPolicy.parseAppShortcutUri("  appshortcut://com.demo/sc_1  ")
        )
    }

    @Test
    fun screenToolPreflight_enforcesOverlayAndCaptureChannelOrder() {
        val controllerNoCapture = evaluateScreenToolPreflight(
            kind = ScreenToolKind.REGION_SCREENSHOT,
            canDrawOverlays = false,
            hasAccessibilityService = false,
            hasPrivilegedCapture = false,
            checkOverlayFirst = false
        )
        assertTrue(controllerNoCapture is ScreenToolPreflightDecision.MissingCaptureChannel)

        val quickActionNoOverlay = evaluateScreenToolPreflight(
            kind = ScreenToolKind.SCREEN_ASSISTANT,
            canDrawOverlays = false,
            hasAccessibilityService = false,
            hasPrivilegedCapture = false,
            checkOverlayFirst = true
        )
        assertTrue(quickActionNoOverlay is ScreenToolPreflightDecision.MissingOverlayPermission)

        val privilegedProceed = evaluateScreenToolPreflight(
            kind = ScreenToolKind.SCREEN_ASSISTANT,
            canDrawOverlays = true,
            hasAccessibilityService = false,
            hasPrivilegedCapture = true,
            checkOverlayFirst = false
        )
        assertEquals(ScreenToolPreflightDecision.Proceed, privilegedProceed)
    }

    @Test
    fun launchMainSettings_delegatesThroughActivityEntryRequestsPortWithoutRootActivityImport() {
        var openedScreen: String? = null
        var forced: Boolean? = null
        val ownerCtx = FakeHostContext(
            requests = object : ActivityEntryRequests {
                override fun openMainSettings(openScreen: String?, forceSettings: Boolean): Boolean {
                    openedScreen = openScreen
                    forced = forceSettings
                    return true
                }

                override fun openWidgetPicker(request: WidgetPickerRequest): Boolean = false
                override fun openPhotoCubePicker(request: PhotoCubePickerRequest): Boolean = false
                override fun requestBluetoothPermission(): Boolean = true
            }
        )
        assertTrue(AppAndIntentLauncher.launchMainSettings(ownerCtx, openScreen = "SCREEN_ASSISTANT"))
        assertEquals("SCREEN_ASSISTANT", openedScreen)
        assertEquals(true, forced)

        val nonOwnerCtx = FakeHostContext(requests = null)
        assertFalse(AppAndIntentLauncher.launchMainSettings(nonOwnerCtx))
        assertTrue(
            AppRuntimeLogStore.query(category = RuntimeLogCategory.OVERLAY, limit = 10)
                .any { it.code == "MAIN_SETTINGS_HOST_MISSING" }
        )
    }

    @Test
    fun accessibilityKeepAlive_privilegeGrantDowngradeChain_coversAllPathsAndPropagatesCancellationOrError() = runBlocking {
        // 1. Already granted -> zero privileged calls.
        var rootCalls = 0
        var shizukuCalls = 0
        val already = AccessibilityKeepAliveManager.resolveWriteSecureSettingsGrant(
            hasPermission = { true },
            hasActiveRoot = { true },
            runActiveRootGrant = { rootCalls++ },
            isShizukuAvailable = { true },
            runShizukuGrant = { shizukuCalls++; "ok" },
            requestRootAuthorization = { false },
            adbCommand = "adb shell pm grant pkg perm"
        )
        assertTrue(already.isSuccess)
        assertEquals(0, rootCalls)
        assertEquals(0, shizukuCalls)

        // 2. Active Root fails -> falls back to Shizuku and succeeds.
        var granted = false
        val viaShizuku = AccessibilityKeepAliveManager.resolveWriteSecureSettingsGrant(
            hasPermission = { granted },
            hasActiveRoot = { true },
            runActiveRootGrant = { rootCalls++ },
            isShizukuAvailable = { true },
            runShizukuGrant = { shizukuCalls++; granted = true; "" },
            requestRootAuthorization = { false },
            adbCommand = "adb shell pm grant pkg perm"
        )
        assertTrue(viaShizuku.isSuccess)
        assertTrue(viaShizuku.getOrThrow().contains("Shizuku"))
        assertEquals(1, rootCalls)
        assertEquals(1, shizukuCalls)

        // 3. All channels fail -> returns ADB fallback guidance and logs PRIVILEGE warning.
        val allFailed = AccessibilityKeepAliveManager.resolveWriteSecureSettingsGrant(
            hasPermission = { false },
            hasActiveRoot = { false },
            runActiveRootGrant = {},
            isShizukuAvailable = { true },
            runShizukuGrant = { "permission denied" },
            requestRootAuthorization = { false },
            adbCommand = "adb shell pm grant com.example.dev android.permission.WRITE_SECURE_SETTINGS"
        )
        assertTrue(allFailed.isFailure)
        assertTrue(allFailed.exceptionOrNull()!!.message!!.contains("adb shell pm grant"))
        assertTrue(
            AppRuntimeLogStore.query(category = RuntimeLogCategory.PRIVILEGE, limit = 20)
                .any { it.code == "A11Y_PERM_GRANT_FALLBACK" }
        )

        // 4. CancellationException and fatal Error propagate cleanly.
        var cancelled = false
        try {
            AccessibilityKeepAliveManager.resolveWriteSecureSettingsGrant(
                hasPermission = { false },
                hasActiveRoot = { true },
                runActiveRootGrant = { throw CancellationException("user cancelled") },
                isShizukuAvailable = { false },
                runShizukuGrant = { "" },
                requestRootAuthorization = { false },
                adbCommand = "adb"
            )
        } catch (_: CancellationException) {
            cancelled = true
        }
        assertTrue(cancelled)

        var sawFatal = false
        try {
            AccessibilityKeepAliveManager.resolveWriteSecureSettingsGrant(
                hasPermission = { false },
                hasActiveRoot = { false },
                runActiveRootGrant = {},
                isShizukuAvailable = { true },
                runShizukuGrant = { throw AssertionError("fatal shizuku invariant") },
                requestRootAuthorization = { false },
                adbCommand = "adb"
            )
        } catch (_: AssertionError) {
            sawFatal = true
        }
        assertTrue(sawFatal)
    }

    @Test
    fun appShellExecutor_validatesCommandBoundsAndMapsRootResults() = runBlocking {
        val ctx = FakeHostContext()
        var blankRejected = false
        try {
            AppShellExecutor.execute(ctx, "   ", ShellExecutionMode.NORMAL)
        } catch (_: IllegalArgumentException) {
            blankRejected = true
        }
        assertTrue(blankRejected)

        var overlongRejected = false
        try {
            AppShellExecutor.execute(ctx, "a".repeat(4097), ShellExecutionMode.NORMAL)
        } catch (_: IllegalArgumentException) {
            overlongRejected = true
        }
        assertTrue(overlongRejected)

        val timedOut = AppShellExecutor.mapRootCommandResultToShellResult(
            RootCommandResult(RootStatus.TimedOut, null, "", "", "Root命令超时已终止"),
            elapsedMs = -50L
        )
        assertEquals(ShellExecutionStatus.TIMED_OUT, timedOut.status)
        assertTrue(timedOut.timedOut)
        assertEquals(0L, timedOut.elapsedMs)
        assertEquals("Root命令超时已终止", timedOut.output)

        val combined = AppShellExecutor.mapRootCommandResultToShellResult(
            RootCommandResult(RootStatus.Granted, 0, "hello\n", "warn\n", "ok"),
            elapsedMs = 123L
        )
        assertEquals(ShellExecutionStatus.COMPLETED, combined.status)
        assertEquals("hello\nwarn", combined.output)
        assertEquals(123L, combined.elapsedMs)
    }

    @Test
    fun shizukuUserServiceClient_logsTimeoutNullBindingAndBindingDiedDiagnostics() = runBlocking {
        val now = AtomicInteger(1_000)
        val conns = CopyOnWriteArrayList<ServiceConnection>()
        val bindAttempt = AtomicInteger(0)
        val binder = object : Binder() {
            override fun isBinderAlive(): Boolean = true
        }
        val client = ShizukuUserServiceClient(
            serviceClassName = "FakeService",
            tag = "radio-test",
            processSuffix = "radios",
            version = 1,
            connectTimeoutMs = 30L,
            failureCooldownMs = 5_000L,
            clockMs = { now.get().toLong() },
            bindAction = { _, conn ->
                conns += conn
                when (bindAttempt.incrementAndGet()) {
                    1 -> Unit // let connect #1 time out
                    2 -> conn.onNullBinding(ComponentName("com.example.dev", "FakeService"))
                    else -> conn.onServiceConnected(ComponentName("com.example.dev", "FakeService"), binder)
                }
            },
            unbindAction = { _, _ -> },
            mainDispatcherProvider = { Dispatchers.Unconfined }
        )
        val ctx = FakeHostContext()

        // 1. Connect times out -> returns null, enters cooldown, and logs SHIZUKU_BIND_TIMEOUT.
        assertNull(client.connect(ctx))
        assertTrue(
            AppRuntimeLogStore.query(category = RuntimeLogCategory.PRIVILEGE, limit = 20)
                .any { it.code == "SHIZUKU_BIND_TIMEOUT" }
        )
        // During cooldown window, subsequent connect immediately returns null without rebinding.
        assertNull(client.connect(ctx))
        assertEquals(1, conns.size)

        // 2. Advance past cooldown on the SAME client -> triggers onNullBinding, logs SHIZUKU_NULL_BINDING, re-enters cooldown.
        now.addAndGet(10_000)
        assertNull(client.connect(ctx))
        assertEquals(2, conns.size)
        assertTrue(
            AppRuntimeLogStore.query(category = RuntimeLogCategory.PRIVILEGE, limit = 20)
                .any { it.code == "SHIZUKU_NULL_BINDING" }
        )
        assertNull(client.connect(ctx))
        assertEquals(2, conns.size)

        // 3. Advance past cooldown again on the SAME client -> recovers and connects cleanly, then handles onBindingDied.
        now.addAndGet(10_000)
        assertEquals(binder as IBinder, client.connect(ctx))
        assertEquals(3, conns.size)
        conns.last().onBindingDied(ComponentName("com.example.dev", "FakeService"))
        assertNull(client.peekLiveBinder())
        assertTrue(
            AppRuntimeLogStore.query(category = RuntimeLogCategory.PRIVILEGE, limit = 20)
                .any { it.code == "SHIZUKU_BINDING_DIED" }
        )
    }

    @Test
    fun decoupledDataPolicyContracts_workCleanlyAcrossPrivilegeAndScreenAssistant() = runBlocking {
        // EditableTextPolicy (Layer 1) rejects NUL bytes and decodes valid UTF-8 with BOM stripped.
        assertThrows(IllegalArgumentException::class.java) {
            decodeEditableText("abc\u0000def".toByteArray(Charsets.UTF_8))
        }
        val decoded = decodeEditableText("\uFEFFhello".toByteArray(Charsets.UTF_8))
        assertEquals("hello", decoded.text)
        assertEquals(64, decoded.fingerprint.length)

        // BreenoSystemProtocol & BreenoTilePolicy (Layer 1) + UserRootSession unauthorized fail-closed.
        assertEquals(
            "com.coloros.directui/.RecognizeTile",
            BreenoTilePolicy.selectPreferredTile(
                listOf("com.coloros.directui/.RecognizeTile", "com.oplus.directui/.OtherTile"),
                activeSysuiTiles = "wifi,custom(com.coloros.directui/.RecognizeTile)"
            )
        )
        val unauthorizedBreeno = UserRootSession.runBreenoDirectCommand(
            installedPackages = listOf(BreenoSystemProtocol.servicePackage),
            serviceComponent = BreenoSystemProtocol.component
        )
        assertFalse(unauthorizedBreeno.succeeded)
        assertFalse(UserRootSession.runPrivilegeAction(PrivilegeAction.WIFI_STATE).succeeded)
    }

    @Test
    fun userRootSession_oversizedReadFileReturnsBusinessErrorWithoutKillingSession() = runBlocking {
        val observedLimits = CopyOnWriteArrayList<Int>()
        UserRootSession.resetForTests(
            executor = RootExecutor { req ->
                if (req.entryMarker == null) {
                    RootProcessOutcome(0, "0\n".toByteArray())
                } else {
                    observedLimits += req.maxBytes
                    val bytes = if (req.command.contains("/data/oversized.bin")) {
                        ByteArray(129) { 'X'.code.toByte() }
                    } else {
                        ByteArray(128) { 'A'.code.toByte() }
                    }
                    RootProcessOutcome(0, bytes, "${req.entryMarker}:0\n")
                }
            },
            probe = { "/synthetic/su" }
        )
        assertTrue(UserRootSession.requestAuthorization().succeeded)
        val epoch = UserRootSession.authorizedEpoch()!!

        // Oversized file (+1 byte sentinel) fails with business limit error while keeping the Root session alive.
        val failure = runCatching {
            UserRootSession.runFileRequest(RootReadRequest.ReadFile("/data/oversized.bin", 128))
        }.exceptionOrNull()
        assertNotNull(failure)
        assertTrue(failure!!.message.orEmpty().contains("上限"))
        assertEquals(129, observedLimits.first())
        assertEquals(RootStatus.Granted, UserRootSession.status.value)
        assertTrue(UserRootSession.isAuthorizationCurrent(epoch))

        // Follow-up normal read on the SAME session succeeds without re-authorization.
        val exact = UserRootSession.runFileRequest(RootReadRequest.ReadFile("/data/exact.bin", 128))
        assertEquals(128, exact.size)
        assertTrue(UserRootSession.isAuthorizationCurrent(epoch))

        // Entry NUL guard rejects before hitting Root transport and preserves the healthy session.
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { UserRootSession.runBoundedCommand("echo bad\u0000cmd", 4096, 2_000L) }
        }
        assertTrue(UserRootSession.isAuthorizationCurrent(epoch))

        // Transport-level payload limit evaluation returns structured failure instead of throwing.
        val overLimitOutcome = evaluateRootTransportPayload(
            exitCode = 0,
            output = ByteArray(10),
            errors = "marker:0\n".toByteArray(),
            maxBytes = 8
        )
        assertNull(overLimitOutcome.exitCode)
        assertEquals(0, overLimitOutcome.bytes.size)
        assertTrue(overLimitOutcome.stderr.contains("上限"))
    }

    @Test
    fun appCatalogIconCache_isolatesBrokenAppLabelAndNeverCachesFailedEmptyList() {
        fun makeResolveInfo(pkg: String): ResolveInfo = ResolveInfo().apply {
            activityInfo = ActivityInfo().apply { packageName = pkg }
        }

        val items = listOf(
            makeResolveInfo("com.alpha.app"),
            makeResolveInfo("com.broken.oem"),
            makeResolveInfo("com.zeta.app")
        )
        val catalog = AppCatalogIconCache.buildInstalledAppCatalog(items) { info ->
            when (info.activityInfo.packageName) {
                "com.broken.oem" -> throw RuntimeException("OEM broken label resource")
                "com.alpha.app" -> "Alpha"
                else -> "Zeta"
            }
        }
        assertEquals(3, catalog.size)
        assertEquals("com.broken.oem", catalog.first { it.packageName == "com.broken.oem" }.label)
        assertTrue(
            AppRuntimeLogStore.query(category = RuntimeLogCategory.OVERLAY, limit = 20)
                .any { it.code == "APP_LABEL_LOAD_FAIL" }
        )

        // Cold query failure returns emptyList() WITHOUT caching it, so next call retries and succeeds.
        AppCatalogIconCache.invalidateInstalledAppList()
        val queryAttempts = AtomicInteger(0)
        val first = AppCatalogIconCache.getInstalledAppsSyncWithQuery(forceRefresh = false) {
            if (queryAttempts.incrementAndGet() == 1) null else catalog
        }
        assertTrue(first.isEmpty())
        val second = AppCatalogIconCache.getInstalledAppsSyncWithQuery(forceRefresh = false) {
            queryAttempts.incrementAndGet()
            catalog
        }
        assertEquals(3, second.size)
        assertEquals(2, queryAttempts.get())

        // Warm cache + forceRefresh failure preserves previous non-empty catalog instead of wiping it.
        val third = AppCatalogIconCache.getInstalledAppsSyncWithQuery(forceRefresh = true) { null }
        assertEquals(3, third.size)
    }

    @Test
    fun quickActionUriParsing_canonicalizesCaseAndColonWhitespaceConsistently() {
        assertEquals(
            ParsedQuickActionUri.Action("android.intent.action.MAIN"),
            QuickActionIntentGuard.parseQuickActionUri("  ACTION:   android.intent.action.MAIN  ")
        )
        assertEquals(
            ParsedQuickActionUri.Action("screenshot_region"),
            QuickActionIntentGuard.parseQuickActionUri("Action: screenshot_region")
        )
        assertEquals(
            ParsedQuickActionUri.Category("android.intent.category.HOME"),
            QuickActionIntentGuard.parseQuickActionUri("CATEGORY:  android.intent.category.HOME")
        )
        assertEquals(
            ParsedQuickActionUri.IntentScheme("intent:#Intent;package=com.demo;end"),
            QuickActionIntentGuard.parseQuickActionUri("INTENT:   #Intent;package=com.demo;end")
        )
        assertNull(QuickActionIntentGuard.parseQuickActionUri("INTENT:   "))
        assertNull(QuickActionIntentGuard.parseQuickActionUri("ACTION:   "))
        assertEquals(
            "com.demo" to "sc_2",
            ShortcutDiscoveryPolicy.parseAppShortcutUri("APPSHORTCUT://com.demo/sc_2")
        )

        // Uppercase + whitespace after colon must still hit the unscoped MAIN protection guard.
        val ctx = FakeHostContext()
        val unscopedMain = QuickActionItem(
            id = "bad_main",
            title = "App",
            intentUri = "ACTION:  android.intent.action.MAIN",
            packageName = ""
        )
        assertFalse(AppAndIntentLauncher.launchQuickAction(ctx, unscopedMain))
    }

    @Test
    fun appOverlayHostBridge_usesBalFallbackAndPropagatesFatalErrors() {
        val ctx = FakeHostContext()
        val recordedCodes = CopyOnWriteArrayList<Int>()
        val bridge = AppOverlayHostBridge(ctx) { _, _, requestCode, _ ->
            recordedCodes += requestCode
            true
        }
        assertTrue(bridge.openMainSettings(openScreen = null, forceSettings = false))
        assertTrue(bridge.requestBluetoothPermission())
        assertTrue(bridge.openWidgetPicker(WidgetPickerRequest(pageId = "p1")))
        assertTrue(bridge.openPhotoCubePicker(PhotoCubePickerRequest(pageId = "p1")))
        assertEquals(4, recordedCodes.size)
        assertEquals(4, recordedCodes.toSet().size)

        // Non-fatal Exception is isolated and logged.
        val failingBridge = AppOverlayHostBridge(ctx) { _, _, _, _ ->
            throw IllegalStateException("BAL blocked")
        }
        assertFalse(failingBridge.openMainSettings(openScreen = null, forceSettings = false))
        assertFalse(failingBridge.requestBluetoothPermission())
        assertTrue(
            AppRuntimeLogStore.query(category = RuntimeLogCategory.OVERLAY, limit = 20)
                .any { it.code == "MAIN_SETTINGS_LAUNCH_FAIL" }
        )
        assertTrue(
            AppRuntimeLogStore.query(category = RuntimeLogCategory.PRIVILEGE, limit = 20)
                .any { it.code == "BT_PERMISSION_LAUNCH_FAIL" }
        )

        // Fatal JVM Errors must never be swallowed.
        val oomBridge = AppOverlayHostBridge(ctx) { _, _, _, _ -> throw OutOfMemoryError("fatal") }
        assertThrows(OutOfMemoryError::class.java) {
            oomBridge.openMainSettings(openScreen = null, forceSettings = false)
        }
        assertThrows(OutOfMemoryError::class.java) {
            oomBridge.requestBluetoothPermission()
        }
        assertThrows(OutOfMemoryError::class.java) {
            oomBridge.openWidgetPicker(WidgetPickerRequest(pageId = "p1"))
        }
        assertThrows(OutOfMemoryError::class.java) {
            oomBridge.openPhotoCubePicker(PhotoCubePickerRequest(pageId = "p1"))
        }
    }

    @Test
    fun accessibilityKeepAlive_isolatesNonFatalChannelExceptionsDuringDowngrade() = runBlocking {
        // 1. Active Root throws non-fatal exception -> smoothly falls back to Shizuku and succeeds.
        var granted = false
        val viaShizuku = AccessibilityKeepAliveManager.resolveWriteSecureSettingsGrant(
            hasPermission = { granted },
            hasActiveRoot = { true },
            runActiveRootGrant = { throw IllegalStateException("root transport glitch") },
            isShizukuAvailable = { true },
            runShizukuGrant = { granted = true; "ok" },
            requestRootAuthorization = { false },
            adbCommand = "adb shell pm grant com.demo perm"
        )
        assertTrue(viaShizuku.isSuccess)
        assertTrue(viaShizuku.getOrThrow().contains("Shizuku"))
        assertTrue(
            AppRuntimeLogStore.query(category = RuntimeLogCategory.PRIVILEGE, limit = 20)
                .any { it.code == "A11Y_PERM_ROOT_FAIL" }
        )

        // 2. Shizuku and Root auth request both throw non-fatal exceptions -> returns ADB Result.failure cleanly.
        val fallback = AccessibilityKeepAliveManager.resolveWriteSecureSettingsGrant(
            hasPermission = { false },
            hasActiveRoot = { false },
            runActiveRootGrant = {},
            isShizukuAvailable = { true },
            runShizukuGrant = { throw RuntimeException("shizuku binder died") },
            requestRootAuthorization = { throw IllegalStateException("root dialog failed") },
            adbCommand = "adb shell pm grant com.demo android.permission.WRITE_SECURE_SETTINGS"
        )
        assertTrue(fallback.isFailure)
        assertTrue(fallback.exceptionOrNull()!!.message!!.contains("adb shell pm grant"))
        val logs = AppRuntimeLogStore.query(category = RuntimeLogCategory.PRIVILEGE, limit = 30)
        assertTrue(logs.any { it.code == "A11Y_PERM_SHIZUKU_FAIL" })
        assertTrue(logs.any { it.code == "A11Y_PERM_ROOT_AUTH_FAIL" })
        assertTrue(logs.any { it.code == "A11Y_PERM_GRANT_FALLBACK" })
    }

    @Test
    fun shizukuParcelReplies_rejectEmptyOrTruncatedPayloads() {
        fun readerOf(vararg items: Any?): ShizukuReplyParcelReader {
            val queue = ArrayDeque(items.toList())
            return object : ShizukuReplyParcelReader {
                override fun dataAvail(): Int = queue.size * 4
                override fun readInt(): Int = (queue.removeFirst() as? Int) ?: 0
                override fun readString(): String? = queue.removeFirst() as? String
            }
        }

        // Empty, truncated, and null-string Shell replies must throw instead of returning COMPLETED(0).
        assertThrows(IllegalStateException::class.java) { parseShizukuShellReply(readerOf(), 10L) }
        assertThrows(IllegalStateException::class.java) { parseShizukuShellReply(readerOf(0), 10L) }
        assertThrows(IllegalStateException::class.java) { parseShizukuShellReply(readerOf(0, 0), 10L) }
        assertThrows(IllegalStateException::class.java) { parseShizukuShellReply(readerOf(0, 0, null), 10L) }
        assertThrows(IllegalStateException::class.java) { parseShizukuShellReply(readerOf(7, 0, "bad"), 10L) }

        val validShell = parseShizukuShellReply(readerOf(0, 0, "hello", 0), 42L)
        assertEquals(ShellExecutionStatus.COMPLETED, validShell.status)
        assertEquals(0, validShell.exitCode)
        assertEquals("hello", validShell.output)
        assertFalse(validShell.outputTruncated)

        // Same-class check for ShizukuRadioSession reply parsing.
        assertThrows(IllegalStateException::class.java) { parseShizukuRadioReply(readerOf()) }
        assertThrows(IllegalStateException::class.java) { parseShizukuRadioReply(readerOf(0)) }
        assertThrows(IllegalStateException::class.java) { parseShizukuRadioReply(readerOf(0, null)) }
        assertEquals(0 to "Wi-Fi is enabled", parseShizukuRadioReply(readerOf(0, "Wi-Fi is enabled")))
    }

    @Test
    fun shizukuUserServiceClient_completesInFlightOnBindFailureAndProtectsSharedBinder() = runBlocking {
        val ctx = FakeHostContext()

        // 1. bindAction throwing CancellationException must immediately complete inFlightConnect (never hang).
        val cancelClient = ShizukuUserServiceClient(
            serviceClassName = "FakeService",
            tag = "cancel-bind",
            processSuffix = "test",
            version = 1,
            connectTimeoutMs = 30_000L,
            bindAction = { _, _ -> throw CancellationException("bind cancelled") },
            unbindAction = { _, _ -> },
            mainDispatcherProvider = { Dispatchers.Unconfined }
        )
        assertNull(cancelClient.connect(ctx))
        assertFalse(cancelClient.hasInFlightConnect())

        // 1b. bindAction throwing fatal Error must still complete inFlightConnect immediately and propagate the Error.
        val uncaught = AtomicReference<Throwable?>(null)
        val errorHandler = CoroutineExceptionHandler { _, throwable -> uncaught.set(throwable) }
        val errorClient = ShizukuUserServiceClient(
            serviceClassName = "FakeService",
            tag = "error-bind",
            processSuffix = "test",
            version = 1,
            connectTimeoutMs = 30_000L,
            bindAction = { _, _ -> throw AssertionError("fatal shizuku bind error") },
            unbindAction = { _, _ -> },
            mainDispatcherProvider = { Dispatchers.Unconfined + errorHandler }
        )
        assertNull(errorClient.connect(ctx))
        assertFalse(errorClient.hasInFlightConnect())
        assertTrue(uncaught.get() is AssertionError)

        // 2. Concurrent withOneShotBinder callers must not kill the shared binder until the last lease exits.
        val unbindCount = AtomicInteger(0)
        val binder = object : Binder() {
            override fun isBinderAlive(): Boolean = true
        }
        val sharedClient = ShizukuUserServiceClient(
            serviceClassName = "FakeService",
            tag = "shared-oneshot",
            processSuffix = "test",
            version = 1,
            connectTimeoutMs = 2_000L,
            bindAction = { _, conn ->
                conn.onServiceConnected(ComponentName("com.example.dev", "FakeService"), binder)
            },
            unbindAction = { _, _ -> unbindCount.incrementAndGet() },
            mainDispatcherProvider = { Dispatchers.Unconfined }
        )
        val firstEntered = CompletableDeferred<Unit>()
        val releaseSecond = CompletableDeferred<Unit>()
        val firstJob = async {
            sharedClient.withOneShotBinder(ctx) { b ->
                assertEquals(binder as IBinder, b)
                firstEntered.complete(Unit)
                "first"
            }
        }
        val secondJob = async {
            firstEntered.await()
            sharedClient.withOneShotBinder(ctx) { b ->
                assertEquals(binder as IBinder, b)
                releaseSecond.await()
                assertEquals(binder as IBinder, sharedClient.peekLiveBinder())
                "second"
            }
        }
        // Wait for firstJob to finish while secondJob is still holding the binder.
        assertEquals("first", firstJob.await())
        // Ensure secondJob entered before checking; if secondJob wasn't active yet, unbindCount may be 1 and re-bound.
        releaseSecond.complete(Unit)
        assertEquals("second", secondJob.await())
        assertNull(sharedClient.peekLiveBinder())
        assertTrue(unbindCount.get() >= 1)

        // Strict deterministic overlap: hold both leases simultaneously before releasing lease 1.
        unbindCount.set(0)
        val lease1Entered = CompletableDeferred<Unit>()
        val lease2Entered = CompletableDeferred<Unit>()
        val allowLease1Exit = CompletableDeferred<Unit>()
        val allowLease2Exit = CompletableDeferred<Unit>()
        val overlap1 = async(Dispatchers.Default) {
            sharedClient.withOneShotBinder(ctx) { b ->
                assertEquals(binder as IBinder, b)
                lease1Entered.complete(Unit)
                allowLease1Exit.await()
            }
        }
        lease1Entered.await()
        val overlap2 = async(Dispatchers.Default) {
            sharedClient.withOneShotBinder(ctx) { b ->
                assertEquals(binder as IBinder, b)
                lease2Entered.complete(Unit)
                allowLease2Exit.await()
            }
        }
        lease2Entered.await()
        allowLease1Exit.complete(Unit)
        overlap1.await()
        // Lease 2 is still active -> binder must stay alive and unbindCount must remain 0.
        assertEquals(0, unbindCount.get())
        assertEquals(binder as IBinder, sharedClient.peekLiveBinder())
        allowLease2Exit.complete(Unit)
        overlap2.await()
        assertEquals(1, unbindCount.get())
        assertNull(sharedClient.peekLiveBinder())

        // 3. Persistent connect() protects binder from being torn down by an interleaved withOneShotBinder().
        unbindCount.set(0)
        assertEquals(binder as IBinder, sharedClient.connect(ctx))
        sharedClient.withOneShotBinder(ctx) { b -> assertEquals(binder as IBinder, b) }
        assertEquals(0, unbindCount.get())
        assertEquals(binder as IBinder, sharedClient.peekLiveBinder())
        sharedClient.close()
        assertEquals(1, unbindCount.get())
    }

    @Test
    fun appUpdateManager_fallsBackOnNon200ApiResponseBlocksTraversalAndFallsBackDirtyMirror() = runBlocking {
        // 1. Non-200 HTTP response returned directly (without throwing IOException) must still fall back to Atom.
        val sha = "a".repeat(64)
        val atomXml = """
            <feed xmlns="http://www.w3.org/2005/Atom">
              <entry>
                <link rel="alternate" type="text/html" href="$GITHUB_OFFICIAL_RELEASES_BASE/tag/v2.43.0"/>
                <updated>2026-12-26T04:00:00Z</updated>
                <title>GlobalMinusOne v2.43.0</title>
                <content type="html">&lt;p&gt;Notes&lt;/p&gt;</content>
              </entry>
            </feed>
        """.trimIndent()
        val sumsText = "$sha  GlobalMinusOne-v2.43.0-release-20261226.apk\n"
        val nonThrowingHttp = GitHubHttpClient { url, _, _ ->
            when {
                url.startsWith(GITHUB_REPO_API_BASE) -> GitHubHttpResponse(403, "rate limited".toByteArray())
                url.endsWith("releases.atom") -> GitHubHttpResponse(200, atomXml.toByteArray())
                url.endsWith("SHA256SUMS.txt") -> GitHubHttpResponse(200, sumsText.toByteArray())
                else -> GitHubHttpResponse(404, ByteArray(0))
            }
        }
        val release = fetchReleaseWithFallback(
            channel = AppUpdateChannel.STABLE,
            currentVersion = "2.42.0",
            currentIsPrerelease = false,
            mirrorPrefix = "",
            http = nonThrowingHttp
        )
        assertNotNull(release)
        assertEquals("v2.43.0", release!!.tagName)

        // 2. Path traversal apkAssetName is rejected before any download occurs.
        val tempCache = Files.createTempDirectory("gmo-update-test").toFile()
        try {
            listOf("../escape.apk", "sub/a.apk", "a\\b.apk", "", "bad.txt", "a\u0000.apk").forEach { bad ->
                assertThrows(IllegalArgumentException::class.java) {
                    AppUpdateManager.resolveSafeUpdateApkTarget(tempCache, bad)
                }
            }
            val safeTarget = AppUpdateManager.resolveSafeUpdateApkTarget(tempCache, release.apkAssetName)
            assertEquals(File(tempCache, "app-updates").canonicalFile, safeTarget.canonicalFile.parentFile)

            // 3. Mirror returning dirty HTTP 200 (especially Atom path with apkSizeBytes = 0L) falls back to official URL.
            val attemptedUrls = CopyOnWriteArrayList<String>()
            val mirrorUrl = "https://mirror.example.com/${release.apkDownloadUrl}"
            val verifiedFile = AppUpdateManager.downloadAndVerifyApkWithRunner(
                cacheDir = tempCache,
                release = release,
                candidateUrls = listOf(mirrorUrl, release.apkDownloadUrl),
                downloadAttempt = { url, target ->
                    attemptedUrls += url
                    if (url == mirrorUrl) {
                        target.writeText("<html>dirty mirror 200</html>")
                        "0".repeat(64)
                    } else {
                        target.writeBytes(byteArrayOf(0x50, 0x4B, 0x03, 0x04))
                        sha
                    }
                },
                verifyTarget = { _, actualSha ->
                    check(actualSha == sha) { "安装包 SHA-256 校验失败" }
                }
            )
            assertEquals(listOf(mirrorUrl, release.apkDownloadUrl), attemptedUrls)
            assertTrue(verifiedFile.isFile)
            assertTrue(
                AppRuntimeLogStore.query(category = RuntimeLogCategory.UPDATE, limit = 20)
                    .any { it.code == "UPDATE_MIRROR_VERIFY_FALLBACK" }
            )

            // 4. Concurrent downloadAndVerifyApkWithRunner calls are strictly serialized by mutex.
            val activeDownloads = AtomicInteger(0)
            val maxConcurrent = AtomicInteger(0)
            val gateStarted = CompletableDeferred<Unit>()
            val releaseGate = CompletableDeferred<Unit>()
            val secondLaunched = CompletableDeferred<Unit>()
            val secondEnteredBody = CompletableDeferred<Unit>()
            val firstDownload = async(Dispatchers.Default) {
                AppUpdateManager.downloadAndVerifyApkWithRunner(
                    cacheDir = tempCache,
                    release = release,
                    candidateUrls = listOf(release.apkDownloadUrl),
                    downloadAttempt = { _, target ->
                        val cur = activeDownloads.incrementAndGet()
                        maxConcurrent.accumulateAndGet(cur, ::maxOf)
                        gateStarted.complete(Unit)
                        releaseGate.await()
                        target.writeBytes(byteArrayOf(1, 2))
                        activeDownloads.decrementAndGet()
                        sha
                    },
                    verifyTarget = { _, _ -> }
                )
            }
            gateStarted.await()
            val secondDownload = async(Dispatchers.Default) {
                secondLaunched.complete(Unit)
                AppUpdateManager.downloadAndVerifyApkWithRunner(
                    cacheDir = tempCache,
                    release = release,
                    candidateUrls = listOf(release.apkDownloadUrl),
                    downloadAttempt = { _, target ->
                        secondEnteredBody.complete(Unit)
                        val cur = activeDownloads.incrementAndGet()
                        maxConcurrent.accumulateAndGet(cur, ::maxOf)
                        target.writeBytes(byteArrayOf(1, 2))
                        activeDownloads.decrementAndGet()
                        sha
                    },
                    verifyTarget = { _, _ -> }
                )
            }
            secondLaunched.await()
            // Wait long enough that without downloadMutex the second coroutine would enter downloadAttempt.
            assertEquals(null, withTimeoutOrNull(120L) { secondEnteredBody.await() })
            assertEquals(1, activeDownloads.get())
            releaseGate.complete(Unit)
            firstDownload.await()
            secondDownload.await()
            assertEquals(1, maxConcurrent.get())
        } finally {
            tempCache.deleteRecursively()
        }
    }

    @Test
    fun shizukuUserServiceClient_failedOneShotDoesNotClobberPersistentAttachment() = runBlocking {
        val ctx = object : ContextWrapper(null) {
            override fun getApplicationContext(): Context = this
            override fun getPackageName(): String = "com.example.dev"
        }
        val binder = object : Binder() {
            override fun isBinderAlive(): Boolean = true
        }
        val unbindCount = AtomicInteger(0)
        var bindAttempt = 0
        val client = ShizukuUserServiceClient(
            serviceClassName = "FakeService",
            tag = "TestShizuku",
            processSuffix = "test_oneshot_race",
            version = 1,
            connectTimeoutMs = 2_000L,
            bindAction = { _, conn ->
                bindAttempt++
                if (bindAttempt == 1) {
                    conn.onNullBinding(ComponentName("com.example.dev", "FakeService"))
                } else {
                    conn.onServiceConnected(ComponentName("com.example.dev", "FakeService"), binder)
                }
            },
            unbindAction = { _, _ -> unbindCount.incrementAndGet() },
            mainDispatcherProvider = { Dispatchers.Unconfined }
        )
        // One-shot fails to bind (remote == null), then persistent connect succeeds; subsequent
        // one-shot returning non-null must never clear persistentAttached or unbind the shared connection.
        val firstRes = client.withOneShotBinder(ctx) { b -> b }
        assertNull(firstRes)
        val persistent = client.connect(ctx)
        assertEquals(binder as IBinder, persistent)
        val unbindsBefore = unbindCount.get()
        client.withOneShotBinder(ctx) { b -> assertEquals(binder as IBinder, b) }
        assertEquals(unbindsBefore, unbindCount.get())
        assertEquals(binder as IBinder, client.connect(ctx))
    }
}
