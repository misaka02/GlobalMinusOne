package com.example.globalminusone.system.agent

import android.app.AppOpsManager
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Environment
import android.os.PowerManager
import android.os.Process
import android.provider.Settings
import com.example.globalminusone.core.async.runCatchingCancellable
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.agent.AgentPrivacySettings
import com.example.globalminusone.data.agent.AgentPromptBuilder
import com.example.globalminusone.data.agent.AgentToolRegistry
import com.example.globalminusone.data.backup.WebDavSyncCredentialsStore
import com.example.globalminusone.data.customcard.CustomCardPackageStore
import com.example.globalminusone.data.diagnostics.AgentLogRedactor
import com.example.globalminusone.data.diagnostics.AppRuntimeLogStore
import com.example.globalminusone.data.diagnostics.RuntimeLogCategory
import com.example.globalminusone.data.diagnostics.RuntimeLogLevel
import com.example.globalminusone.data.storage.TransferStashStore
import com.example.globalminusone.system.ScreenToolRequestsOwner
import com.example.globalminusone.system.SystemAccessibilityActionsOwner
import com.example.globalminusone.system.ai.CapturedScreenAttachment
import com.example.globalminusone.system.ai.ScreenCaptureAiBridge
import com.example.globalminusone.system.privilege.UserRootSession
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class RuntimeHealthSnapshot(
    val serviceRunning: Boolean,
    val accessibilityConnected: Boolean,
    val canDrawOverlays: Boolean,
    val canWriteSettings: Boolean,
    val storageGranted: Boolean,
    val notificationPolicyGranted: Boolean,
    val usageAccessGranted: Boolean,
    val batteryOptIgnored: Boolean,
    val overlaySummary: String,
    val foregroundPackage: String,
    val persistenceError: String?,
    val webDavSummary: String,
    val customCardCount: Int,
    val customCardErrorCount: Int,
    val rootAuthorized: Boolean,
    val privilegedCaptureReady: Boolean,
    val heapUsedMb: Long,
    val heapMaxMb: Long
) {
    fun toReadableReport(): String = buildString {
        appendLine("• 服务状态：${if (serviceRunning) "运行中" else "未运行"} | 悬浮窗：$overlaySummary")
        val opt = listOf(storageGranted, canWriteSettings, notificationPolicyGranted, usageAccessGranted, batteryOptIgnored).count { it }
        appendLine("• 核心权限：悬浮窗=${yesNo(canDrawOverlays)} | 无障碍=${yesNo(accessibilityConnected)} | 可选=$opt/5")
        appendLine("• 前台包名：${foregroundPackage.ifBlank { "未知" }} | 堆内存：${heapUsedMb}/${heapMaxMb} MB")
        appendLine("• 配置写入：${persistenceError ?: "正常"} | WebDAV：${webDavSummary.ifBlank { "未同步" }}")
        val cardLine = "• 自定义卡片：已装 $customCardCount 张（异常 $customCardErrorCount 张）"
        appendLine("$cardLine | Root=${yesNo(rootAuthorized)} | 特权识屏=${yesNo(privilegedCaptureReady)}")
    }.trimEnd()

    private fun yesNo(v: Boolean): String = if (v) "已就绪" else "未开启"
}

/** Executes Tier 0 read-only self-inspection and diagnostics tools for Self-Agent and Diagnostics UI. */
internal object SelfAgentReadTools {
    fun collectHealth(context: Context, repository: MinusOneRepository): RuntimeHealthSnapshot {
        val state = repository.state.value
        val app = context.applicationContext
        val cards = runCatchingCancellable { CustomCardPackageStore.forAppFilesDir(app.filesDir).listInstalled() }.getOrDefault(emptyList())
        val webdav = runCatchingCancellable { WebDavSyncCredentialsStore.load(app) }.getOrNull()
        val rt = Runtime.getRuntime()
        val usedMb = ((rt.totalMemory() - rt.freeMemory()).coerceAtLeast(0L)) / (1024L * 1024L)
        val maxMb = rt.maxMemory() / (1024L * 1024L)
        val nm = app.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
        val pm = app.getSystemService(Context.POWER_SERVICE) as? PowerManager
        val a11yReady = (app as? SystemAccessibilityActionsOwner)?.currentSystemAccessibilityActions() != null
        val privCapture = (app as? ScreenToolRequestsOwner)?.screenToolRequests?.supportsPrivilegedScreenCapture(app) == true
        return RuntimeHealthSnapshot(
            serviceRunning = state.triggerConfig.serviceEnabled && repository.isOverlayServiceRunning.value,
            accessibilityConnected = a11yReady,
            canDrawOverlays = Settings.canDrawOverlays(app),
            canWriteSettings = Settings.System.canWrite(app),
            storageGranted = isStorageGranted(app),
            notificationPolicyGranted = nm?.isNotificationPolicyAccessGranted == true,
            usageAccessGranted = isUsageGranted(app),
            batteryOptIgnored = pm?.isIgnoringBatteryOptimizations(app.packageName) == true,
            overlaySummary = repository.overlayLayerStatus.value.summaryText(),
            foregroundPackage = repository.currentForegroundPackage.value,
            persistenceError = repository.persistenceError.value,
            webDavSummary = webdav?.lastSyncSummary.orEmpty(),
            customCardCount = cards.size,
            customCardErrorCount = cards.count { it.meta.lastError.isNotBlank() },
            rootAuthorized = UserRootSession.authorizedEpoch() != null,
            privilegedCaptureReady = privCapture,
            heapUsedMb = usedMb,
            heapMaxMb = maxMb
        )
    }

    fun executeReadTool(
        context: Context,
        repository: MinusOneRepository,
        privacy: AgentPrivacySettings,
        toolName: String,
        args: JsonObject,
        attachedCapture: CapturedScreenAttachment? = null
    ): String = when (toolName) {
        AgentToolRegistry.TOOL_GET_HEALTH -> getHealthJson(context, repository)
        AgentToolRegistry.TOOL_QUERY_LOGS -> queryLogsJson(args)
        AgentToolRegistry.TOOL_INSPECT_PANEL -> SelfAgentLayoutInspector.inspectPanelStructure(context, repository, args)
        AgentToolRegistry.TOOL_INSPECT_ALL_SETTINGS -> SelfAgentSettingsCatalog.inspectAllSettings(context, repository, args)
        AgentToolRegistry.TOOL_LOOKUP_CATALOG -> SelfAgentSettingsCatalog.lookupAppCatalog(args)
        AgentToolRegistry.TOOL_INSPECT_CONTENT -> inspectContentJson(context, repository, privacy, args)
        AgentToolRegistry.TOOL_GET_LATEST_CAPTURE -> getLatestCaptureJson(attachedCapture)
        AgentToolRegistry.TOOL_SEARCH_APPS -> searchInstalledAppsJson(context, args)
        else -> "{\"error\":\"不支持的只读工具：$toolName\"}"
    }

    private fun getHealthJson(context: Context, repository: MinusOneRepository): String {
        val h = collectHealth(context, repository)
        return buildJsonObject {
            put("serviceRunning", h.serviceRunning)
            put("accessibilityConnected", h.accessibilityConnected)
            put("canDrawOverlays", h.canDrawOverlays)
            put("canWriteSettings", h.canWriteSettings)
            put("storageGranted", h.storageGranted)
            put("notificationPolicyGranted", h.notificationPolicyGranted)
            put("usageAccessGranted", h.usageAccessGranted)
            put("batteryOptIgnored", h.batteryOptIgnored)
            put("overlaySummary", h.overlaySummary)
            put("foregroundPackage", h.foregroundPackage)
            put("persistenceError", h.persistenceError ?: "")
            put("webDavSummary", h.webDavSummary)
            put("customCardCount", h.customCardCount)
            put("customCardErrorCount", h.customCardErrorCount)
            put("rootAuthorized", h.rootAuthorized)
            put("privilegedCaptureReady", h.privilegedCaptureReady)
            put("heapUsedMb", h.heapUsedMb)
            put("heapMaxMb", h.heapMaxMb)
        }.toString()
    }

    private fun queryLogsJson(args: JsonObject): String {
        val levelArg = args["level"]?.jsonPrimitive?.contentOrNull?.trim()?.uppercase(Locale.ROOT)
        val catArg = args["category"]?.jsonPrimitive?.contentOrNull?.trim()?.uppercase(Locale.ROOT)
        val limit = (args["limit"]?.jsonPrimitive?.intOrNull ?: 30).coerceIn(1, 100)
        val level = RuntimeLogLevel.entries.firstOrNull { it.name == levelArg }
        val category = RuntimeLogCategory.entries.firstOrNull { it.name == catArg }
        val fmt = SimpleDateFormat("MM-dd HH:mm:ss", Locale.ROOT)
        val crash = AppRuntimeLogStore.lastCrash.value
        val logs = AppRuntimeLogStore.query(level = level, category = category, limit = limit)
        return buildJsonObject {
            put("totalBuffered", AppRuntimeLogStore.entries.value.size)
            crash?.let { c ->
                put("lastCrash", buildJsonObject {
                    put("time", fmt.format(Date(c.timestampMs)))
                    put("thread", c.threadName)
                    put("summary", c.summary)
                    put("trace", c.redactedTrace.take(800))
                })
            }
            put("entries", buildJsonArray {
                logs.forEach { e ->
                    add(buildJsonObject {
                        put("time", fmt.format(Date(e.timestampMs)))
                        put("level", e.level.name)
                        put("category", e.category.name)
                        put("code", e.code)
                        if (e.refId.isNotBlank()) put("refId", e.refId)
                        put("message", e.message)
                    })
                }
            })
        }.toString()
    }

    private fun inspectContentJson(
        context: Context,
        repository: MinusOneRepository,
        privacy: AgentPrivacySettings,
        args: JsonObject
    ): String {
        val scope = args["scope"]?.jsonPrimitive?.contentOrNull?.trim()?.lowercase(Locale.ROOT).orEmpty().ifBlank { "all" }
        val query = args["query"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty().lowercase(Locale.ROOT)
        val state = repository.state.value
        val blocked = mutableListOf<String>()
        return buildJsonObject {
            if (scope == "all" || scope == "todos") putTodosIfAllowed(privacy, state.todos, query, blocked)
            if (scope == "all" || scope == "note") putNoteIfAllowed(privacy, state.noteText, query, blocked)
            if (scope == "all" || scope == "clipboard") putClipboardIfAllowed(privacy, state.clipboardHistory, query, blocked)
            if (scope == "all" || scope == "stash") putStashIfAllowed(context, privacy, query, blocked)
            if (blocked.isNotEmpty()) put("privacyBlocked", "以下模块尚未授权AI读取：${blocked.joinToString(", ")}")
        }.toString()
    }

    private fun getLatestCaptureJson(attachedCapture: CapturedScreenAttachment?): String {
        val snap = attachedCapture
            ?: return "{\"available\":false,\"message\":\"本次对话未附加截屏或识屏内容，请让用户先点击「区域截屏/OCR提字」或「引用上次识屏」\"}"
        return buildJsonObject {
            put("available", true)
            put("summary", AgentPromptBuilder.buildAttachmentContextPrefix(snap.sourceLabel, snap.width, snap.height, snap.ocrText))
            put("hasImage", snap.imageBase64Jpeg.isNotBlank())
        }.toString()
    }

    private fun searchInstalledAppsJson(context: Context, args: JsonObject): String {
        val query = args["query"]?.jsonPrimitive?.contentOrNull?.trim()?.lowercase(Locale.ROOT).orEmpty()
        val limit = (args["limit"]?.jsonPrimitive?.intOrNull ?: 30).coerceIn(1, 60)
        val pm = context.packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val resolved = runCatchingCancellable { pm.queryIntentActivities(intent, 0) }.getOrDefault(emptyList())
        data class AppHit(val label: String, val pkg: String, val activity: String, val score: Int)
        val seen = HashSet<String>()
        val all = resolved.mapNotNull { ri ->
            val info = ri.activityInfo ?: return@mapNotNull null
            val pkg = info.packageName?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            if (!seen.add(pkg)) return@mapNotNull null
            val label = runCatchingCancellable { ri.loadLabel(pm).toString().trim() }.getOrDefault("").ifBlank { pkg }
            val ll = label.lowercase(Locale.ROOT)
            val pl = pkg.lowercase(Locale.ROOT)
            val matchScore = when {
                query.isEmpty() -> 2
                ll == query -> 0
                ll.startsWith(query) || pl.startsWith(query) -> 1
                ll.contains(query) || pl.contains(query) -> 2
                else -> -1
            }
            if (matchScore < 0) null else AppHit(label, pkg, info.name.orEmpty(), matchScore)
        }.sortedWith(compareBy<AppHit> { it.score }.thenBy { it.label.lowercase(Locale.ROOT) })
        val hits = all.take(limit)
        return buildJsonObject {
            put("count", hits.size)
            put("totalMatched", all.size)
            put("items", buildJsonArray {
                hits.forEach { a ->
                    add(buildJsonObject {
                        put("label", a.label)
                        put("packageName", a.pkg)
                        if (a.activity.isNotBlank()) put("activityName", a.activity)
                    })
                }
            })
        }.toString()
    }

    private fun isStorageGranted(context: Context): Boolean = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        Environment.isExternalStorageManager()
    } else {
        context.checkSelfPermission(android.Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
    }

    private fun isUsageGranted(context: Context): Boolean {
        val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as? AppOpsManager ?: return false
        @Suppress("DEPRECATION")
        val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            appOps.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName)
        } else {
            appOps.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName)
        }
        return mode == AppOpsManager.MODE_ALLOWED
    }
}

private fun kotlinx.serialization.json.JsonObjectBuilder.putTodosIfAllowed(
    privacy: AgentPrivacySettings,
    todos: List<com.example.globalminusone.data.TodoItem>,
    query: String,
    blocked: MutableList<String>
) {
    if (!privacy.allowReadTodos) { blocked += "todos"; return }
    val filtered = if (query.isEmpty()) todos else todos.filter { it.content.lowercase(Locale.ROOT).contains(query) }
    put("todos", buildJsonArray {
        filtered.take(40).forEach { t ->
            add(buildJsonObject {
                put("id", t.id)
                put("text", AgentLogRedactor.redact(t.content, 120))
                put("done", t.done)
            })
        }
    })
}

private fun kotlinx.serialization.json.JsonObjectBuilder.putNoteIfAllowed(
    privacy: AgentPrivacySettings,
    noteText: String,
    query: String,
    blocked: MutableList<String>
) {
    if (!privacy.allowReadNotes) { blocked += "note"; return }
    val effective = if (query.isEmpty()) noteText else {
        noteText.lineSequence().filter { it.lowercase(Locale.ROOT).contains(query) }.joinToString("\n")
    }
    put("noteText", AgentLogRedactor.redact(effective, 1200))
}

private fun kotlinx.serialization.json.JsonObjectBuilder.putClipboardIfAllowed(
    privacy: AgentPrivacySettings,
    history: List<com.example.globalminusone.data.ClipboardRecord>,
    query: String,
    blocked: MutableList<String>
) {
    if (!privacy.allowReadClipboard) { blocked += "clipboard"; return }
    val filtered = if (query.isEmpty()) history else history.filter { it.text.lowercase(Locale.ROOT).contains(query) }
    put("clipboardCount", filtered.size)
    put("clipboard", buildJsonArray {
        filtered.take(15).forEach { c ->
            add(buildJsonObject {
                put("id", c.id)
                put("pinned", c.pinned)
                put("text", AgentLogRedactor.redact(c.text, 160))
            })
        }
    })
}

private fun kotlinx.serialization.json.JsonObjectBuilder.putStashIfAllowed(
    context: Context,
    privacy: AgentPrivacySettings,
    query: String,
    blocked: MutableList<String>
) {
    if (!privacy.allowReadStash) { blocked += "stash"; return }
    TransferStashStore.ensureLoaded(context)
    val stash = TransferStashStore.items.value
    val filtered = if (query.isEmpty()) stash else stash.filter {
        it.textPayload.lowercase(Locale.ROOT).contains(query) || it.title.lowercase(Locale.ROOT).contains(query)
    }
    put("stashCount", filtered.size)
    put("stash", buildJsonArray {
        filtered.take(15).forEach { s ->
            add(buildJsonObject {
                put("id", s.id)
                put("title", AgentLogRedactor.redact(s.textPayload.ifBlank { s.title }, 120))
            })
        }
    })
}
