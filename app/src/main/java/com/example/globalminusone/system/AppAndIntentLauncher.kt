package com.example.globalminusone.system

import android.app.ActivityOptions
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.compose.ui.graphics.ImageBitmap
import com.example.globalminusone.core.async.runCatchingCancellable
import com.example.globalminusone.core.ports.ActivityEntryRequestsOwner
import com.example.globalminusone.data.QuickActionItem
import com.example.globalminusone.data.diagnostics.RuntimeLogCategory
import com.example.globalminusone.system.launch.AppCatalogIconCache
import com.example.globalminusone.system.launch.ParsedQuickActionUri
import com.example.globalminusone.system.launch.QuickActionIntentGuard
import com.example.globalminusone.system.launch.ScreenToolKind
import com.example.globalminusone.system.launch.ScreenToolPreflightDecision
import com.example.globalminusone.system.launch.evaluateScreenToolPreflight
import kotlinx.coroutines.flow.StateFlow

data class InstalledAppInfo(
    val packageName: String,
    val label: String,
    val icon: Drawable?
)

/** Thread-safe pure-Kotlin LRU cache (safe in both Android runtime and JVM unit tests). */
internal class BoundedMemoryLruCache<K, V>(private val maxEntries: Int) {
    private val map = object : LinkedHashMap<K, V>(maxEntries, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<K, V>?): Boolean {
            return size > maxEntries
        }
    }

    @Synchronized
    fun get(key: K): V? = map[key]

    @Synchronized
    fun put(key: K, value: V): V? = map.put(key, value)

    @Synchronized
    fun remove(key: K): V? = map.remove(key)

    @Synchronized
    fun evictAll() {
        map.clear()
    }

    @Synchronized
    fun trimToSize(maxSize: Int) {
        val target = maxSize.coerceAtLeast(0)
        val it = map.entries.iterator()
        while (map.size > target && it.hasNext()) {
            it.next()
            it.remove()
        }
    }

    @Synchronized
    fun size(): Int = map.size
}

object AppAndIntentLauncher {

    val cacheGeneration: StateFlow<Int> get() = AppCatalogIconCache.cacheGeneration
    val appListGeneration: StateFlow<Int> get() = AppCatalogIconCache.appListGeneration

    fun notifyCacheUpdated() = AppCatalogIconCache.notifyCacheUpdated()
    fun invalidateInstalledAppList() = AppCatalogIconCache.invalidateInstalledAppList()
    fun onPackageChanged(packageName: String) = AppCatalogIconCache.onPackageChanged(packageName)
    fun syncPinnedPackages(packageNames: Collection<String>) = AppCatalogIconCache.syncPinnedPackages(packageNames)
    fun pinPackages(packageNames: Collection<String>) = AppCatalogIconCache.pinPackages(packageNames)
    fun peekAppInfoCached(packageName: String): InstalledAppInfo? = AppCatalogIconCache.peekAppInfoCached(packageName)
    fun peekAppIconBitmap(packageName: String): ImageBitmap? = AppCatalogIconCache.peekAppIconBitmap(packageName)
    fun isKnownMissingPackage(packageName: String): Boolean = AppCatalogIconCache.isKnownMissingPackage(packageName)
    fun evictAppCache(packageName: String) = AppCatalogIconCache.evictAppCache(packageName)
    fun trimMemoryCaches(severe: Boolean) = AppCatalogIconCache.trimMemoryCaches(severe)

    /** Resolve package name with intent URI component/package fallback for imported shortcuts. */
    fun resolveEffectivePackageName(packageName: String, intentUri: String = ""): String =
        com.example.globalminusone.data.operations.resolveEffectivePackageName(packageName, intentUri)

    suspend fun getAppInfoCached(
        context: Context,
        packageName: String,
        notify: Boolean = true
    ): InstalledAppInfo? = AppCatalogIconCache.getAppInfoCached(context, packageName, notify)

    suspend fun prewarmPackages(context: Context, packageNames: Collection<String>) =
        AppCatalogIconCache.prewarmPackages(context, packageNames)

    fun getInstalledAppsSync(context: Context, forceRefresh: Boolean = false): List<InstalledAppInfo> =
        AppCatalogIconCache.getInstalledAppsSync(context, forceRefresh)

    suspend fun getInstalledApps(context: Context, forceRefresh: Boolean = false): List<InstalledAppInfo> =
        AppCatalogIconCache.getInstalledApps(context, forceRefresh)

    fun getAppInfo(context: Context, packageName: String): InstalledAppInfo? =
        AppCatalogIconCache.getAppInfo(context, packageName)

    /**
     * 适配 Android 12~16 后台启动限制 (BAL - Background Activity Launch)
     * Routes through Layer-0 [ActivityEntryRequestsOwner] so `system/` never imports root Activities directly.
     */
    fun launchMainSettings(context: Context, openScreen: String? = null): Boolean {
        val owner = (context.applicationContext ?: context) as? ActivityEntryRequestsOwner
        if (owner == null) {
            SystemDiagnostics.warn(
                RuntimeLogCategory.OVERLAY,
                "MAIN_SETTINGS_HOST_MISSING",
                "Application 未实现 ActivityEntryRequestsOwner，无法拉起设置"
            )
            return false
        }
        return owner.activityEntryRequests.openMainSettings(openScreen = openScreen, forceSettings = true)
    }

    internal fun normalizeLaunchPackageName(raw: String): String? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null
        if (trimmed.any { it.code <= 32 || it.code == 127 || it == '/' || it == '\\' }) return null
        return trimmed
    }

    internal fun buildSafeSearchUrl(
        searchEngineUrl: String,
        query: String,
        encode: (String) -> String = Uri::encode
    ): String? {
        val cleanQuery = query.trim()
        val cleanTemplate = searchEngineUrl.trim()
        if (cleanQuery.isEmpty() || !QuickActionIntentGuard.validateSearchEngineUrl(cleanTemplate)) return null
        val encodedQuery = encode(cleanQuery)
        return if (cleanTemplate.contains("%s")) {
            cleanTemplate.replace("%s", encodedQuery)
        } else {
            "$cleanTemplate$encodedQuery"
        }
    }

    private fun showToastOnMain(context: Context, message: String, duration: Int = Toast.LENGTH_SHORT) {
        val mainLooper = runCatchingCancellable { android.os.Looper.getMainLooper() }.getOrNull()
        if (mainLooper == null || android.os.Looper.myLooper() == mainLooper) {
            runCatchingCancellable { Toast.makeText(context, message, duration).show() }
        } else {
            android.os.Handler(mainLooper).post {
                runCatchingCancellable { Toast.makeText(context, message, duration).show() }
            }
        }
    }

    /** Sends an Activity [intent] via PendingIntent + BAL options first, falling back to direct `startActivity`. */
    internal fun launchActivityWithBalFallback(
        context: Context,
        intent: Intent,
        requestCode: Int,
        failureToast: String? = null
    ): Boolean {
        val options = buildLaunchOptionsBundle()
        val launched = runCatchingCancellable {
            val pending = PendingIntent.getActivity(
                context,
                requestCode,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            pending.send(context, 0, null, null, null, null, options)
            true
        }.getOrElse { piError ->
            SystemDiagnostics.warn(
                RuntimeLogCategory.OVERLAY,
                "BAL_PENDING_INTENT_FAIL",
                "PendingIntent 后台拉起失败，回退直接 startActivity",
                piError
            )
            runCatchingCancellable {
                context.startActivity(intent, options)
                true
            }.getOrElse { actError ->
                SystemDiagnostics.warn(
                    RuntimeLogCategory.OVERLAY,
                    "BAL_DIRECT_START_FAIL",
                    "直接 startActivity 后台拉起失败",
                    actError
                )
                false
            }
        }
        if (!launched && !failureToast.isNullOrBlank()) {
            showToastOnMain(context, failureToast, Toast.LENGTH_LONG)
        }
        return launched
    }

    private fun buildLaunchOptionsBundle(): Bundle? {
        return if (Build.VERSION.SDK_INT >= 34) {
            @Suppress("DEPRECATION")
            val mode = if (Build.VERSION.SDK_INT >= 36) {
                ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOW_ALWAYS
            } else {
                ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED
            }
            ActivityOptions.makeBasic()
                .setPendingIntentBackgroundActivityStartMode(mode)
                .toBundle()
        } else {
            null
        }
    }

    /**
     * 启动应用：通过 PendingIntent 与直接 startActivity 双重保障
     */
    fun launchApp(context: Context, packageName: String): Boolean {
        val cleanPkg = normalizeLaunchPackageName(packageName)
        if (cleanPkg == null) {
            SystemDiagnostics.warn(RuntimeLogCategory.OVERLAY, "APP_LAUNCH_INVALID_PKG", "忽略无效应用包名")
            showToastOnMain(context, "应用包名无效，无法启动")
            return false
        }
        return runCatchingCancellable {
            val intent = context.packageManager.getLaunchIntentForPackage(cleanPkg)
            if (intent == null) {
                SystemDiagnostics.warn(
                    RuntimeLogCategory.OVERLAY,
                    "APP_LAUNCH_NO_INTENT",
                    "未找到可启动入口: $cleanPkg"
                )
                showToastOnMain(context, "应用未安装、已停用或没有可启动入口")
                return@runCatchingCancellable false
            }
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
            launchActivityWithBalFallback(context, intent, cleanPkg.hashCode())
        }.getOrElse { failure ->
            SystemDiagnostics.error(
                RuntimeLogCategory.OVERLAY,
                "APP_LAUNCH_FAIL",
                "启动应用失败: $cleanPkg",
                failure
            )
            false
        }
    }

    /**
     * 启动快捷动作项 (QuickActionItem)
     * 支持 action:、category:、intent: 与标准 URL Scheme
     */
    fun launchQuickAction(context: Context, item: QuickActionItem): Boolean {
        val rawUri = item.intentUri.trim()
        val schemeError = QuickActionIntentGuard.validateUriScheme(rawUri)
        val parsed = if (schemeError == null) QuickActionIntentGuard.parseQuickActionUri(rawUri) else null
        if (parsed == null) {
            showToastOnMain(context, schemeError ?: "快捷方式目标为空")
            return false
        }
        dispatchBuiltInQuickAction(context, parsed)?.let { return it }
        // A saved application card uses MAIN plus packageName. An unscoped MAIN
        // intent can resolve to Home/Settings when the requested app is absent.
        if (parsed is ParsedQuickActionUri.Action && parsed.action == "android.intent.action.MAIN") {
            if (item.packageName.isBlank()) {
                showToastOnMain(context, "请先为此卡片选择应用")
                return false
            }
            return launchApp(context, item.packageName)
        }
        ShortcutDiscoveryPolicy.parseAppShortcutUri(parsed.canonicalUri)?.let { shortcutRef ->
            return launchAppShortcutRef(context, item.packageName, shortcutRef)
        }
        return launchExternalQuickActionIntent(context, item, parsed)
    }

    private fun dispatchBuiltInQuickAction(context: Context, parsed: ParsedQuickActionUri): Boolean? {
        if (parsed !is ParsedQuickActionUri.Action) return null
        return when (parsed.action) {
            "screenshot_region" -> launchScreenToolQuickAction(context, ScreenToolKind.REGION_SCREENSHOT)
            "screen_assistant" -> launchScreenToolQuickAction(context, ScreenToolKind.SCREEN_ASSISTANT)
            "breeno_touch" -> {
                context.screenToolRequests().breenoTouch(context)
                true
            }
            "com.example.globalminusone.MAIN" -> launchMainSettings(context)
            "eye_protection" -> {
                val repo = com.example.globalminusone.data.MinusOneRepository.getInstance(context)
                repo.updateAdvancedConfig { it.copy(eyeProtectionEnabled = !it.eyeProtectionEnabled) }
                showToastOnMain(context, "已切换护眼模式")
                true
            }
            "media_play_pause" -> dispatchMediaPlayPause(context)
            else -> null
        }
    }

    private fun launchScreenToolQuickAction(context: Context, kind: ScreenToolKind): Boolean {
        val decision = evaluateScreenToolPreflight(
            kind = kind,
            canDrawOverlays = android.provider.Settings.canDrawOverlays(context),
            hasAccessibilityService = context.currentSystemAccessibilityActions() != null,
            hasPrivilegedCapture = context.screenToolRequests().supportsPrivilegedScreenCapture(context),
            checkOverlayFirst = true
        )
        return when (decision) {
            is ScreenToolPreflightDecision.MissingOverlayPermission -> {
                showToastOnMain(context, decision.toastMessage)
                false
            }
            is ScreenToolPreflightDecision.MissingCaptureChannel -> {
                showToastOnMain(context, decision.toastMessage)
                context.panelVisibilityRequests().close(context)
                runCatchingCancellable {
                    context.startActivity(
                        Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    )
                }.onFailure { err ->
                    SystemDiagnostics.warn(RuntimeLogCategory.OVERLAY, "A11Y_SETTINGS_OPEN_FAIL", "打开无障碍设置失败", err)
                }
                false
            }
            ScreenToolPreflightDecision.Proceed -> when (kind) {
                ScreenToolKind.REGION_SCREENSHOT -> context.screenToolRequests().regionScreenshot(context)
                ScreenToolKind.SCREEN_ASSISTANT -> context.screenToolRequests().screenAssistant(context)
            }
        }
    }

    private fun dispatchMediaPlayPause(context: Context): Boolean = runCatchingCancellable {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? android.media.AudioManager
        val wasPlaying = am?.isMusicActive == true
        am?.dispatchMediaKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE))
        am?.dispatchMediaKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_UP, android.view.KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE))
        if (!wasPlaying) {
            showToastOnMain(context, "已发送播放/暂停指令（当前无活跃媒体）")
        }
        true
    }.getOrElse { failure ->
        SystemDiagnostics.warn(RuntimeLogCategory.OVERLAY, "MEDIA_KEY_DISPATCH_FAIL", "媒体播放/暂停按键派发失败", failure)
        false
    }

    private fun launchAppShortcutRef(
        context: Context,
        declaredPackage: String,
        shortcutRef: Pair<String, String>
    ): Boolean {
        if (!isAppShortcutPackageAllowed(declaredPackage, shortcutRef.first)) {
            showToastOnMain(context, "快捷方式目标与应用不一致")
            return false
        }
        val launcherApps = context.getSystemService(Context.LAUNCHER_APPS_SERVICE) as? android.content.pm.LauncherApps
        if (launcherApps != null) {
            val ok = runCatchingCancellable {
                launcherApps.startShortcut(
                    shortcutRef.first,
                    shortcutRef.second,
                    null,
                    buildLaunchOptionsBundle(),
                    android.os.Process.myUserHandle()
                )
                true
            }.getOrElse { failure ->
                SystemDiagnostics.warn(
                    RuntimeLogCategory.OVERLAY,
                    "APP_SHORTCUT_START_FAIL",
                    "启动系统快捷方式失败: ${shortcutRef.first}",
                    failure
                )
                false
            }
            if (ok) return true
        }
        showToastOnMain(context, "无法直接启动该系统快捷方式（需设为默认桌面或授权快捷访问）")
        return false
    }

    private fun launchExternalQuickActionIntent(
        context: Context,
        item: QuickActionItem,
        parsed: ParsedQuickActionUri
    ): Boolean {
        val options = buildLaunchOptionsBundle()
        val canonicalUri = parsed.canonicalUri
        return try {
            val intent = buildQuickActionIntent(context, item, parsed)
            if (item.packageName.isNotBlank()) {
                val componentPackage = intent.component?.packageName
                require(componentPackage == null || componentPackage == item.packageName) { "快捷方式目标与应用不一致" }
                intent.setPackage(item.packageName)
            }
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            QuickActionIntentGuard.validateIntentTarget(context, canonicalUri, intent)
            context.startActivity(intent, options)
            true
        } catch (e: Exception) {
            val safeUri = QuickActionIntentGuard.redactUriForLog(canonicalUri)
            SystemDiagnostics.warn(RuntimeLogCategory.OVERLAY, "QUICK_ACTION_LAUNCH_FAIL", "快捷方式启动失败: $safeUri", e)
            showToastOnMain(
                context,
                if (e is IllegalArgumentException) e.message ?: "快捷方式目标无效" else "无法打开快捷方式: ${item.title}"
            )
            false
        }
    }

    private fun buildQuickActionIntent(
        context: Context,
        item: QuickActionItem,
        parsed: ParsedQuickActionUri
    ): Intent = when (parsed) {
        is ParsedQuickActionUri.Action -> Intent(parsed.action)
        is ParsedQuickActionUri.Category -> Intent(Intent.ACTION_MAIN).addCategory(parsed.category)
        is ParsedQuickActionUri.IntentScheme -> parseScopedIntentUri(context, item.packageName, parsed.uri)
        is ParsedQuickActionUri.ViewUri -> Intent(Intent.ACTION_VIEW, Uri.parse(parsed.uri))
    }

    private fun parseScopedIntentUri(context: Context, packageName: String, uri: String): Intent =
        Intent.parseUri(uri, Intent.URI_INTENT_SCHEME).apply {
            val declaredPackage = packageName.takeIf { it.isNotBlank() }
            require(declaredPackage == null || `package` == null || `package` == declaredPackage) { "快捷方式目标与应用不一致" }
            require(declaredPackage == null || component == null || component?.packageName == declaredPackage) { "快捷方式目标与应用不一致" }
            selector = null
            clipData = null
            flags = 0
            // Only enforce BROWSABLE on completely unscoped implicit intent URIs;
            // explicit components or package-scoped launcher shortcuts rarely declare BROWSABLE.
            if (component == null && `package` == null && categories.isNullOrEmpty()) {
                addCategory(Intent.CATEGORY_BROWSABLE)
            }
            component?.let { target ->
                @Suppress("DEPRECATION")
                val info = context.packageManager.getActivityInfo(target, 0)
                require(
                    info.exported && info.enabled && info.applicationInfo.enabled &&
                        (info.permission.isNullOrBlank() || context.checkSelfPermission(info.permission) == PackageManager.PERMISSION_GRANTED)
                ) { "快捷方式目标未公开或无启动权限" }
            }
        }

    internal fun isAppShortcutPackageAllowed(declaredPackage: String, shortcutPackage: String): Boolean =
        declaredPackage.isBlank() || declaredPackage == shortcutPackage

    /** 聚合搜索跳转：将 %s 替换为编码后的关键词，并在浏览器中打开 */
    fun launchSearch(context: Context, searchEngineUrl: String, query: String) {
        if (query.isBlank()) return
        val targetUrl = buildSafeSearchUrl(searchEngineUrl, query)
        if (targetUrl == null) {
            SystemDiagnostics.warn(
                RuntimeLogCategory.OVERLAY,
                "SEARCH_URL_REJECTED",
                "拒绝非 HTTPS/HTTP 搜索引擎模板: ${QuickActionIntentGuard.redactUriForLog(searchEngineUrl)}"
            )
            showToastOnMain(context, "搜索引擎地址格式无效")
            return
        }
        runCatchingCancellable {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(targetUrl))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent, buildLaunchOptionsBundle())
        }.onFailure { failure ->
            val safeUrl = QuickActionIntentGuard.redactUriForLog(targetUrl)
            SystemDiagnostics.error(RuntimeLogCategory.OVERLAY, "SEARCH_LAUNCH_FAIL", "搜索跳转失败: $safeUrl", failure)
            showToastOnMain(context, "无法打开浏览器")
        }
    }
}
