package com.example.globalminusone.browser

import android.content.ComponentName
import android.content.Context
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.res.Resources
import android.content.res.XmlResourceParser
import android.os.Build
import com.example.globalminusone.core.async.runCatchingCancellable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.xmlpull.v1.XmlPullParser
import java.io.IOException
import java.util.Locale

/** Canonical descriptor for a floating embedded application target. */
data class EmbeddedApplicationTarget(val component: ComponentName, val label: String)

internal sealed class EmbeddedAppResolution {
    data class Supported(val component: ComponentName) : EmbeddedAppResolution()
    data class Unsupported(val reason: String) : EmbeddedAppResolution()
}

private sealed class CookieOpenResult {
    data class Opened(val parser: XmlResourceParser) : CookieOpenResult()
    data object Skip : CookieOpenResult()
    data object EndOfAssets : CookieOpenResult()
}

private data class ManifestResizeScan(
    var appResize: Boolean? = null,
    var activityResize: Boolean? = null,
    var found: Boolean = false,
    var baseSeen: Boolean = false
)

/** Public PackageManager + manifest preflight for menu visibility. The privileged engine checks again. */
object EmbeddedAppTargets {
    private val chrome = setOf("com.android.chrome", "com.chrome.beta", "com.chrome.dev", "com.chrome.canary")
    private const val CHROME_TABBED = "org.chromium.chrome.browser.ChromeTabbedActivity"
    private const val ANDROID = "http://schemas.android.com/apk/res/android"
    private const val MAX_ASSET_COOKIES = 512

    /** All Chrome launcher aliases share one app-window identity and safe native route. */
    fun canonical(component: ComponentName): ComponentName =
        if (component.packageName in chrome) ComponentName(component.packageName, CHROME_TABBED) else component

    /** Performs package/resource I/O off the UI thread; returns [EmbeddedAppResolution] with reason on rejection. */
    internal suspend fun resolveWithReason(context: Context, component: ComponentName): EmbeddedAppResolution =
        withContext(Dispatchers.IO) {
            runCatchingCancellable {
                val pm = context.packageManager
                var target = canonical(component)
                var info = pm.getActivityInfo(target, 0)
                if (component.packageName in chrome) {
                    val resizable = runCatchingCancellable { manifestResizable(pm, info) }.getOrElse {
                        info.applicationInfo.targetSdkVersion >= 24
                    }
                    val browserSupported = runCatchingCancellable {
                        val major = EmbeddedBrowserVersion.major(
                            pm.getPackageInfo(target.packageName, 0).versionName
                        )
                        ChromeLaunchPlan.requireBrowser(Build.VERSION.SDK_INT, major, info.launchMode, true, resizable)
                    }.isSuccess
                    if (browserSupported) {
                        validateComponentEnabled(pm, target, info)
                    } else {
                        target = component
                        info = pm.getActivityInfo(target, 0)
                        validateComponentEnabled(pm, target, info)
                        validateGenericAppCompatibility(info)
                    }
                } else {
                    validateComponentEnabled(pm, target, info)
                    validateGenericAppCompatibility(info)
                }
                EmbeddedAppResolution.Supported(target)
            }.getOrElse { failure ->
                EmbeddedAppResolution.Unsupported(failure.message?.takeIf { it.isNotBlank() } ?: "此应用暂不支持面板小窗")
            }
        }

    /** Performs package/resource I/O off the UI thread; null means no supported in-panel route. */
    suspend fun resolve(context: Context, component: ComponentName): ComponentName? =
        when (val resolution = resolveWithReason(context, component)) {
            is EmbeddedAppResolution.Supported -> resolution.component
            is EmbeddedAppResolution.Unsupported -> null
        }

    private fun validateComponentEnabled(pm: PackageManager, target: ComponentName, info: ActivityInfo) {
        check(info.enabled && info.applicationInfo.enabled && info.exported) {
            "应用入口未导出或已停用，无法以小窗启动"
        }
        val validStates = setOf(
            PackageManager.COMPONENT_ENABLED_STATE_DEFAULT,
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED
        )
        check(pm.getComponentEnabledSetting(target) in validStates &&
            pm.getApplicationEnabledSetting(target.packageName) in validStates) {
            "应用或入口组件当前已被禁用"
        }
    }

    private fun validateGenericAppCompatibility(info: ActivityInfo) {
        val sdk = Build.VERSION.SDK_INT
        check(sdk in 31..37) { "需 Android 12–17 系统" }
        EmbeddedAppLaunchPlan.genericFlags(sdk, info.launchMode, info.documentLaunchMode, true, true)
    }

    // ActivityInfo.resizeMode is hidden. Read the installed manifest through public Resources APIs
    // rather than granting hidden-API exemptions to the unprivileged application process.
    private fun manifestResizable(pm: PackageManager, info: ActivityInfo): Boolean {
        val resources = pm.getResourcesForApplication(info.applicationInfo)
        val expectedActivity = fullActivityName(info.packageName, info.targetActivity ?: info.name)
        val scan = ManifestResizeScan()
        var cookie = 1
        var hasMoreAssets = true
        while (cookie <= MAX_ASSET_COOKIES && hasMoreAssets && !(scan.baseSeen && scan.found)) {
            when (val opened = openManifestCookie(resources, cookie++)) {
                is CookieOpenResult.Opened ->
                    parseManifestXml(opened.parser, resources, info.packageName, expectedActivity, scan)
                CookieOpenResult.Skip -> Unit
                CookieOpenResult.EndOfAssets -> hasMoreAssets = false
            }
        }
        if (!(scan.baseSeen && scan.found)) {
            runCatchingCancellable { resources.assets.openXmlResourceParser("AndroidManifest.xml") }.getOrNull()?.let { parser ->
                parseManifestXml(parser, resources, info.packageName, expectedActivity, scan)
            }
        }
        check(scan.baseSeen || scan.found) { "未能解析应用清单窗口尺寸声明" }
        return EmbeddedResizePolicy.resizable(
            info.applicationInfo.targetSdkVersion, scan.appResize, scan.activityResize
        )
    }

    private fun openManifestCookie(resources: Resources, cookie: Int): CookieOpenResult = try {
        CookieOpenResult.Opened(resources.assets.openXmlResourceParser(cookie, "AndroidManifest.xml"))
    } catch (_: IOException) {
        CookieOpenResult.Skip
    } catch (_: IndexOutOfBoundsException) {
        CookieOpenResult.EndOfAssets
    } catch (_: IllegalArgumentException) {
        CookieOpenResult.EndOfAssets
    }

    private fun parseManifestXml(
        parser: XmlResourceParser,
        resources: Resources,
        packageName: String,
        expectedActivity: String,
        scan: ManifestResizeScan
    ) {
        parser.use {
            var matching = false
            var base = false
            while (it.eventType != XmlPullParser.END_DOCUMENT) {
                if (it.eventType == XmlPullParser.START_TAG) {
                    val scope = handleManifestStartTag(
                        it, resources, packageName, expectedActivity, scan, matching, base
                    )
                    matching = scope.first
                    base = scope.second
                }
                it.next()
            }
        }
    }

    private fun handleManifestStartTag(
        parser: XmlResourceParser,
        resources: Resources,
        packageName: String,
        expectedActivity: String,
        scan: ManifestResizeScan,
        matching: Boolean,
        base: Boolean
    ): Pair<Boolean, Boolean> = when (parser.name) {
        "manifest" -> {
            val nextMatch = parser.getAttributeValue(null, "package") == packageName
            val nextBase = parser.getAttributeValue(null, "split").isNullOrBlank()
            if (nextMatch && nextBase) scan.baseSeen = true
            nextMatch to nextBase
        }
        "application" -> {
            if (matching && base) scan.appResize = readResizeAttribute(parser, resources) ?: scan.appResize
            matching to base
        }
        "activity" -> {
            val rawName = parser.getAttributeValue(ANDROID, "name")
            if (matching && rawName != null && fullActivityName(packageName, rawName) == expectedActivity) {
                scan.found = true
                scan.activityResize = readResizeAttribute(parser, resources) ?: scan.activityResize
            }
            matching to base
        }
        else -> matching to base
    }

    private fun readResizeAttribute(parser: XmlResourceParser, resources: Resources): Boolean? {
        val raw = parser.getAttributeValue(ANDROID, "resizeableActivity") ?: return null
        val resource = parser.getAttributeResourceValue(ANDROID, "resizeableActivity", 0)
        return if (resource != 0) runCatchingCancellable { resources.getBoolean(resource) }.getOrNull()
        else parseManifestBoolean(raw)
    }

    private fun fullActivityName(packageName: String, name: String): String = when {
        name.startsWith('.') -> packageName + name
        '.' !in name -> "$packageName.$name"
        else -> name
    }
}

internal fun parseManifestBoolean(raw: String): Boolean? = when (raw.trim().lowercase(Locale.ROOT)) {
    "true", "-1" -> true
    "false", "0" -> false
    else -> null
}

internal object EmbeddedResizePolicy {
    fun resizable(targetSdk: Int, application: Boolean?, activity: Boolean?): Boolean =
        activity ?: application ?: (targetSdk >= 24)
}
