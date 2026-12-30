package com.example.globalminusone.screenassistant

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.net.Uri
import android.provider.Settings
import android.view.accessibility.AccessibilityNodeInfo
import com.example.globalminusone.core.async.runCatchingCancellable
import com.example.globalminusone.data.diagnostics.AppRuntimeLogStore
import com.example.globalminusone.data.diagnostics.RuntimeLogCategory
import com.example.globalminusone.data.policy.BreenoSystemProtocol
import com.example.globalminusone.data.policy.BreenoTilePolicy
import com.example.globalminusone.system.SystemAccessibilityActions
import com.example.globalminusone.system.findSystemAccessibilityActions
import com.example.globalminusone.system.privilege.RootStatus
import com.example.globalminusone.system.privilege.UserRootSession
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext

internal enum class BreenoPrivilegeChannel(val label: String) { ROOT("Root"), SHIZUKU("Shizuku") }

internal object BreenoPrivilegePolicy {
    fun planExecutionOrder(
        rootGranted: Boolean,
        shizukuAuthorized: Boolean,
        shizukuAvailable: Boolean,
        allowPrivilegedShell: Boolean,
        rootDeniedPreviously: Boolean = false
    ): List<BreenoPrivilegeChannel> {
        val canRoot = rootGranted || (allowPrivilegedShell && !rootDeniedPreviously)
        val canShizuku = shizukuAuthorized || (allowPrivilegedShell && shizukuAvailable)
        if (!canRoot && !canShizuku) return emptyList()
        return buildList {
            if (rootGranted) add(BreenoPrivilegeChannel.ROOT)
            if (shizukuAuthorized && BreenoPrivilegeChannel.SHIZUKU !in this) add(BreenoPrivilegeChannel.SHIZUKU)
            if (canShizuku && BreenoPrivilegeChannel.SHIZUKU !in this) add(BreenoPrivilegeChannel.SHIZUKU)
            if (canRoot && BreenoPrivilegeChannel.ROOT !in this) add(BreenoPrivilegeChannel.ROOT)
        }
    }
}

internal object BreenoQuickSettingsUiPolicy {
    const val systemUi = "com.android.systemui"
    private val containers = setOf("qs_pager", "quick_settings_panel", "qs_panel", "tile_layout")
    private val labels = setOf("小布识屏", "Breeno识屏", "Breeno 识屏", "屏幕识别", "Breeno Touch")

    fun isQsContainer(rootPkg: String?, nodePkg: String?, id: String?, visible: Boolean): Boolean =
        rootPkg == systemUi &&
            nodePkg == systemUi &&
            visible &&
            id != null &&
            id.substringBefore(":id/") == systemUi &&
            id.substringAfter(":id/") in containers

    fun isRecognitionLabel(text: String?): Boolean {
        val v = text?.trim() ?: return false
        if (v in labels) return true
        val parts = v.split(',', '，').map { it.trim() }
        return parts.size == 2 &&
            parts[0] in labels &&
            parts[1] in setOf("开启", "关闭", "已开启", "已关闭", "开", "关", "不可用", "按钮")
    }

    fun canClick(
        rootPkg: String?,
        inQs: Boolean,
        ancestorDistance: Int,
        isContainer: Boolean,
        visible: Boolean,
        enabled: Boolean,
        clickable: Boolean
    ): Boolean = rootPkg == systemUi &&
        inQs &&
        ancestorDistance in 0..4 &&
        !isContainer &&
        visible &&
        enabled &&
        clickable

    fun canPage(id: String?, cls: String?, scrollable: Boolean): Boolean =
        scrollable &&
            id == "$systemUi:id/qs_pager" &&
            (cls?.contains("ViewPager") == true || cls?.endsWith("PagedTileLayout") == true || cls == "android.view.ViewGroup")
}

internal data class BreenoQuickSettingsResult(val sent: Boolean, val message: String)

internal object BreenoQuickSettingsUi {
    private val gate = Mutex()
    private data class Entry(val node: AccessibilityNodeInfo, val parent: Int, val depth: Int)

    private class Tree(val entries: List<Entry>, val rootPackage: String?) : AutoCloseable {
        val containers = entries.indices.filter {
            entries[it].node.let { n ->
                BreenoQuickSettingsUiPolicy.isQsContainer(
                    rootPackage,
                    n.packageName?.toString(),
                    n.viewIdResourceName,
                    n.isVisibleToUser
                )
            }
        }

        fun within(i: Int, c: Int): Boolean {
            var at = i
            repeat(26) {
                if (at == c) return true
                if (at < 0) return false
                at = entries[at].parent
            }
            return false
        }

        fun clickRecognition(): Boolean? {
            for (i in entries.indices) {
                val n = entries[i].node
                val matchedLabel = BreenoQuickSettingsUiPolicy.isRecognitionLabel(n.text?.toString()) ||
                    BreenoQuickSettingsUiPolicy.isRecognitionLabel(n.contentDescription?.toString())
                if (n.packageName?.toString() != BreenoQuickSettingsUiPolicy.systemUi || !n.isVisibleToUser || !matchedLabel) {
                    continue
                }
                val c = containers.firstOrNull { within(i, it) } ?: continue
                var at = i
                repeat(5) { d ->
                    if (at < 0 || !within(at, c)) return@repeat
                    val cand = entries[at].node
                    if (BreenoQuickSettingsUiPolicy.canClick(
                            rootPackage, true, d, at in containers, cand.isVisibleToUser, cand.isEnabled, cand.isClickable
                        )
                    ) {
                        return cand.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                    }
                    at = entries[at].parent
                }
            }
            return null
        }

        fun scrollOnce(): Boolean = entries.indices.singleOrNull { i ->
            entries[i].node.let { n ->
                containers.any { within(i, it) } &&
                    BreenoQuickSettingsUiPolicy.canPage(n.viewIdResourceName, n.className?.toString(), n.isScrollable) &&
                    n.isVisibleToUser
            }
        }?.let { entries[it].node.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD) } ?: false

        @Suppress("DEPRECATION")
        override fun close() {
            entries.forEach { runCatchingCancellable { it.node.recycle() } }
        }
    }

    @Suppress("DEPRECATION")
    private fun snapshot(service: SystemAccessibilityActions): Tree? {
        val root = service.activeWindowRoot() ?: return null
        val entries = ArrayList<Entry>().apply { add(Entry(root, -1, 0)) }
        var handedOff = false
        try {
            var i = 0
            while (i < entries.size && entries.size < 450) {
                appendEntryChildren(entries, i)
                i++
            }
            return Tree(entries, root.packageName?.toString()).also { handedOff = true }
        } finally {
            if (!handedOff) {
                entries.forEach { runCatchingCancellable { it.node.recycle() } }
            }
        }
    }

    private fun appendEntryChildren(entries: MutableList<Entry>, parentIdx: Int) {
        val entry = entries[parentIdx]
        if (entry.depth >= 24) return
        val limit = entry.node.childCount.coerceAtMost(64)
        for (c in 0 until limit) {
            if (entries.size >= 450) break
            entry.node.getChild(c)?.let { entries += Entry(it, parentIdx, entry.depth + 1) }
        }
    }

    suspend fun launch(context: Context): BreenoQuickSettingsResult = withContext(Dispatchers.Main.immediate) {
        if (!gate.tryLock()) return@withContext BreenoQuickSettingsResult(false, "已有系统识屏请求正在处理")
        var opened = false
        var sent = false
        val service = context.findSystemAccessibilityActions()
        try {
            if (service == null) {
                return@withContext BreenoQuickSettingsResult(false, "请先连接已有无障碍服务以点击系统小布识屏磁贴")
            }
            runCatchingCancellable {
                if (snapshot(service)?.use { it.containers.isNotEmpty() } != true) {
                    opened = service.performQuickSettings()
                    if (!opened) return@runCatchingCancellable BreenoQuickSettingsResult(false, "系统未接受打开快捷设置请求")
                }
                pollForRecognitionTile(service, attempts = 6)?.let { clicked ->
                    sent = clicked
                    return@runCatchingCancellable tileClickOutcome(clicked)
                }
                if (snapshot(service)?.use { it.containers.isNotEmpty() && it.scrollOnce() } == true) {
                    pollForRecognitionTile(service, attempts = 3)?.let { clicked ->
                        sent = clicked
                        return@runCatchingCancellable tileClickOutcome(clicked)
                    }
                }
                BreenoQuickSettingsResult(false, "未找到系统小布识屏磁贴；请先将小布识屏添加到系统快捷设置")
            }.getOrElse { err ->
                AppRuntimeLogStore.warn(RuntimeLogCategory.OCR, "BREENO_QS_FAIL", err.message ?: err.javaClass.simpleName)
                BreenoQuickSettingsResult(false, "系统快捷设置节点不可用；请确认无障碍服务已连接及小布识屏磁贴已添加")
            }
        } finally {
            if (opened && !sent && service != null && context.findSystemAccessibilityActions() === service) {
                runCatchingCancellable {
                    if (snapshot(service)?.use { it.containers.isNotEmpty() } == true) service.performBack()
                }
            }
            gate.unlock()
        }
    }

    private suspend fun pollForRecognitionTile(service: SystemAccessibilityActions, attempts: Int): Boolean? {
        repeat(attempts) {
            delay(180)
            snapshot(service)?.use { tree ->
                if (tree.containers.isNotEmpty()) {
                    tree.clickRecognition()?.let { return it }
                }
            }
        }
        return null
    }

    private fun tileClickOutcome(clicked: Boolean): BreenoQuickSettingsResult = BreenoQuickSettingsResult(
        clicked,
        if (clicked) "已点击系统小布识屏磁贴，等待系统识屏响应" else "系统小布识屏磁贴未接受点击"
    )
}

data class BreenoProbeSnapshot(
    val installedPackages: List<String>,
    val launchedExportedTarget: ComponentName?,
    val isDefaultAssistantBreeno: Boolean,
    val recognitionTile: ComponentName? = null,
    val hasDirectService: Boolean = false,
    val shizukuAvailable: Boolean = false,
    val shizukuAuthorized: Boolean = false
)

data class BreenoLaunchOutcome(
    val launched: Boolean,
    val fellBackToBuiltin: Boolean,
    val message: String,
    val installedPackages: List<String>
)

internal object BreenoTouchBridge {
    @Suppress("DEPRECATION")
    private fun resolveDirectService(pm: PackageManager): ServiceInfo? {
        val byAction = runCatchingCancellable {
            pm.queryIntentServices(Intent(BreenoSystemProtocol.action).setPackage(BreenoSystemProtocol.servicePackage), 0)
                .mapNotNull { it.serviceInfo }
        }.getOrDefault(emptyList())
        val cands = if (byAction.isNotEmpty()) {
            byAction
        } else {
            listOfNotNull(
                ComponentName.unflattenFromString(BreenoSystemProtocol.component)?.let {
                    runCatchingCancellable { pm.getServiceInfo(it, 0) }.getOrNull()
                }
            )
        }
        return cands.firstOrNull {
            it.enabled &&
                it.applicationInfo.enabled &&
                (it.applicationInfo.flags and ApplicationInfo.FLAG_SYSTEM != 0) &&
                ComponentName(it.packageName, it.name).flattenToString() == BreenoSystemProtocol.component
        }
    }

    @Suppress("DEPRECATION")
    fun probe(context: Context): BreenoProbeSnapshot {
        val pm = context.packageManager
        val installed = (BreenoTilePolicy.packages + listOf(BreenoSystemProtocol.servicePackage, BreenoSystemProtocol.sidebarPackage))
            .filter { pkg ->
                runCatchingCancellable {
                    pm.getApplicationInfo(pkg, 0).let { it.enabled && it.flags and ApplicationInfo.FLAG_SYSTEM != 0 }
                }.getOrDefault(false)
            }
        val tiles = installed.flatMap { pkg ->
            runCatchingCancellable {
                pm.queryIntentServices(
                    Intent("android.service.quicksettings.action.QS_TILE").setPackage(pkg),
                    PackageManager.GET_META_DATA
                )
            }.getOrDefault(emptyList())
        }.mapNotNull { res ->
            val s = res.serviceInfo ?: return@mapNotNull null
            val validTile = s.enabled &&
                s.exported &&
                s.applicationInfo.enabled &&
                s.permission == "android.permission.BIND_QUICK_SETTINGS_TILE" &&
                BreenoTilePolicy.isRecognitionLabel(s.loadLabel(pm).toString())
            if (!validTile) return@mapNotNull null
            ComponentName(s.packageName, s.name).flattenToString().takeIf(BreenoTilePolicy::validComponent)
        }.distinct()
        val qsOrder = runCatchingCancellable { Settings.Secure.getString(context.contentResolver, "sysui_qs_tiles") }.getOrNull()
        val selectedTile = BreenoTilePolicy.selectPreferredTile(tiles, qsOrder)?.let { ComponentName.unflattenFromString(it) }
        return BreenoProbeSnapshot(
            installedPackages = installed,
            launchedExportedTarget = null,
            isDefaultAssistantBreeno = false,
            recognitionTile = selectedTile,
            hasDirectService = resolveDirectService(pm) != null,
            shizukuAvailable = ShizukuBreenoSession.serviceAvailable(),
            shizukuAuthorized = ShizukuBreenoSession.authorized()
        )
    }

    private suspend fun executePrivilegedChannels(
        context: Context,
        channels: List<BreenoPrivilegeChannel>,
        installed: List<String>,
        tileComp: String? = null,
        svcComp: String? = null
    ): Pair<BreenoPrivilegeChannel?, List<String>> {
        val fails = mutableListOf<String>()
        for (ch in channels) {
            currentCoroutineContext().ensureActive()
            when (ch) {
                BreenoPrivilegeChannel.ROOT -> {
                    val auth = UserRootSession.requestAuthorization()
                    if (!auth.succeeded) {
                        fails += "Root: ${auth.reason}"
                        continue
                    }
                    val res = UserRootSession.runBreenoDirectCommand(installed, tileComp, svcComp)
                    if (res.succeeded) return ch to emptyList()
                    fails += "Root: ${res.reason}"
                }
                BreenoPrivilegeChannel.SHIZUKU -> {
                    if (!ShizukuBreenoSession.authorized() && !ShizukuBreenoSession.requestAuthorization()) {
                        fails += if (ShizukuBreenoSession.serviceAvailable()) "Shizuku: 未获得授权" else "Shizuku: 服务未运行"
                        continue
                    }
                    val res = ShizukuBreenoSession.runBreenoDirectCommand(context, installed, tileComp, svcComp)
                    if (res.succeeded) return ch to emptyList()
                    fails += "Shizuku: ${res.reason}"
                }
            }
        }
        return null to fails
    }

    @Suppress("DEPRECATION")
    private fun tryLaunchSidebarFeature(context: Context, pm: PackageManager): BreenoLaunchOutcome? {
        val feature = Intent(Intent.ACTION_VIEW, Uri.parse(BreenoSystemProtocol.featureUri))
            .setPackage(BreenoSystemProtocol.sidebarPackage)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val activity = runCatchingCancellable {
            pm.resolveActivity(feature, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo
        }.getOrNull() ?: return null
        val isTrusted = activity.exported &&
            activity.enabled &&
            activity.applicationInfo.enabled &&
            activity.packageName == BreenoSystemProtocol.sidebarPackage &&
            (activity.applicationInfo.flags and ApplicationInfo.FLAG_SYSTEM != 0) &&
            (activity.permission.isNullOrBlank() || context.checkSelfPermission(activity.permission) == PackageManager.PERMISSION_GRANTED)
        if (!isTrusted) return null
        val started = runCatchingCancellable {
            context.startActivity(feature.setComponent(ComponentName(activity.packageName, activity.name)))
            true
        }.getOrDefault(false)
        return if (started) {
            BreenoLaunchOutcome(true, false, "已发送系统侧边栏小布识屏功能请求，等待系统界面响应", listOf(activity.packageName))
        } else {
            null
        }
    }

    suspend fun launch(context: Context, allowPrivilegedShell: Boolean): BreenoLaunchOutcome {
        currentCoroutineContext().ensureActive()
        val snap = probe(context)
        val rootStatus = UserRootSession.status.value
        val channels = BreenoPrivilegePolicy.planExecutionOrder(
            rootGranted = rootStatus == RootStatus.Granted,
            shizukuAuthorized = snap.shizukuAuthorized,
            shizukuAvailable = snap.shizukuAvailable,
            allowPrivilegedShell = allowPrivilegedShell,
            rootDeniedPreviously = rootStatus == RootStatus.Denied || rootStatus == RootStatus.Unavailable
        )
        val pm = context.packageManager
        val service = resolveDirectService(pm)
        var directErr: String? = null
        if (channels.isNotEmpty() && service != null) {
            val (ch, fails) = executePrivilegedChannels(context, channels, listOf(service.packageName), svcComp = BreenoSystemProtocol.component)
            if (ch != null) {
                return BreenoLaunchOutcome(
                    true,
                    false,
                    "已通过 ${ch.label} 向系统小布识屏发送全屏识别请求，等待系统界面响应",
                    listOf(service.packageName)
                )
            }
            directErr = fails.joinToString(" / ").takeIf { it.isNotBlank() }
        }
        currentCoroutineContext().ensureActive()
        tryLaunchSidebarFeature(context, pm)?.let { return it }

        val qs = BreenoQuickSettingsUi.launch(context)
        if (qs.sent) return BreenoLaunchOutcome(true, false, qs.message, emptyList())

        fun out(sent: Boolean, msg: String) = BreenoLaunchOutcome(sent, false, msg, snap.installedPackages)
        if (snap.installedPackages.isEmpty()) {
            return out(
                false,
                listOfNotNull(
                    directErr,
                    qs.message,
                    if (service != null && channels.isEmpty()) "此固件存在系统识屏服务，可启用小布特权调用后使用 Root / Shizuku 直达" else null
                ).joinToString("；")
            )
        }
        val tile = snap.recognitionTile ?: return out(
            false,
            listOfNotNull(
                directErr,
                qs.message,
                "未发现可供特权调用的小布识屏磁贴服务",
                if (service != null && channels.isEmpty()) "可启用小布特权调用后使用系统 Root / Shizuku 识屏入口" else null
            ).joinToString("；")
        )
        if (channels.isEmpty()) return out(false, "调用系统识屏磁贴需要先启用小布特权调用（支持 Root 或 Shizuku）")
        val (tileCh, tileFails) = executePrivilegedChannels(context, channels, snap.installedPackages, tileComp = tile.flattenToString())
        return if (tileCh != null) {
            out(true, "已通过 ${tileCh.label} 发送系统小布识屏磁贴请求；系统是否显示识屏界面仍需核对")
        } else {
            val msg = (listOfNotNull(directErr) + tileFails).joinToString("；").ifBlank { "小布识屏请求失败" }
            AppRuntimeLogStore.warn(RuntimeLogCategory.OCR, "BREENO_LAUNCH_FAIL", msg)
            out(false, msg)
        }
    }

    fun defaultAssistConfiguredHint(context: Context): String = runCatchingCancellable {
        Settings.Secure.getString(context.contentResolver, "assistant")
    }.getOrNull().orEmpty().ifBlank { "未指定系统默认语音助手" }
}
