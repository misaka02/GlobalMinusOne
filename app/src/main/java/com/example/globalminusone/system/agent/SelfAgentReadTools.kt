package com.example.globalminusone.system.agent

import android.app.AppOpsManager
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Environment
import android.os.PowerManager
import android.os.Process
import android.provider.Settings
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

data class RuntimeHealthSnapshot(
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
        val cards = runCatching { CustomCardPackageStore.forAppFilesDir(app.filesDir).listInstalled() }.getOrDefault(emptyList())
        val webdav = runCatching { WebDavSyncCredentialsStore.load(app) }.getOrNull()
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
        AgentToolRegistry.TOOL_INSPECT_PANEL -> inspectPanelJson(context, repository, args)
        AgentToolRegistry.TOOL_INSPECT_CONTENT -> inspectContentJson(context, repository, privacy, args)
        AgentToolRegistry.TOOL_GET_LATEST_CAPTURE -> getLatestCaptureJson(attachedCapture)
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

    private fun inspectPanelJson(context: Context, repository: MinusOneRepository, args: JsonObject): String {
        val state = repository.state.value
        val targetPageIdx = args["pageIndex"]?.jsonPrimitive?.intOrNull
        val cards = runCatching { CustomCardPackageStore.forAppFilesDir(context.filesDir).listInstalled() }.getOrDefault(emptyList())
        return buildJsonObject {
            put("currentPageIndex", state.currentPageIndex)
            put("layoutLocked", state.advancedConfig.layoutLocked)
            put("theme", buildThemeJson(state.themeConfig))
            put("trigger", buildTriggerJson(state.triggerConfig))
            put("pages", buildPagesJson(state.pages, targetPageIdx))
            put("scenarioRulesCount", state.advancedConfig.scenarioModes.size)
            put("installedCustomCards", buildJsonArray {
                cards.forEach { r ->
                    add(buildJsonObject {
                        put("id", r.manifest.id)
                        put("name", r.manifest.name)
                        put("runtime", r.manifest.runtime.name)
                        put("enabled", r.meta.enabled)
                        if (r.meta.lastError.isNotBlank()) put("lastError", r.meta.lastError)
                    })
                }
            })
        }.toString()
    }

    private fun buildThemeJson(t: com.example.globalminusone.data.ThemeConfig) = buildJsonObject {
        put("isDarkMode", t.isDarkMode)
        put("panelWidthPercent", t.panelWidthPercent)
        put("panelHeightPercent", t.panelHeightPercent)
        put("cardSpacingDp", t.cardSpacingDp)
        put("cardCornerRadiusDp", t.cardCornerRadiusDp)
    }

    private fun buildTriggerJson(tr: com.example.globalminusone.data.TriggerConfig) = buildJsonObject {
        put("way", tr.triggerWay.name)
        put("position", tr.triggerPosition.name)
        put("touchWidthPercent", tr.touchWidthPercent)
        put("touchVisible", tr.touchVisible)
    }

    private fun buildPagesJson(pages: List<com.example.globalminusone.data.PageConfig>, filterIdx: Int?) = buildJsonArray {
        pages.forEachIndexed { idx, page ->
            if (filterIdx != null && idx != filterIdx) return@forEachIndexed
            add(buildJsonObject {
                put("index", idx); put("id", page.id); put("name", page.name); put("subPanelId", page.subPanelId)
                put("layoutType", page.layoutType.name); put("gridColumns", page.gridColumnCount); put("cardCount", page.components.size)
                put("cards", buildJsonArray {
                    page.components.take(30).forEach { c ->
                        add(buildJsonObject {
                            put("id", c.id); put("type", c.type.name); put("title", c.title)
                            if (c.packageName.isNotBlank()) put("pkg", c.packageName)
                        })
                    }
                })
            })
        }
    }

    private fun inspectContentJson(
        context: Context,
        repository: MinusOneRepository,
        privacy: AgentPrivacySettings,
        args: JsonObject
    ): String {
        val scope = args["scope"]?.jsonPrimitive?.contentOrNull?.trim()?.lowercase(Locale.ROOT).orEmpty().ifBlank { "all" }
        val state = repository.state.value
        val blocked = mutableListOf<String>()
        return buildJsonObject {
            if (scope == "all" || scope == "todos") putTodosIfAllowed(privacy, state.todos, blocked)
            if (scope == "all" || scope == "note") putNoteIfAllowed(privacy, state.noteText, blocked)
            if (scope == "all" || scope == "clipboard") putClipboardIfAllowed(privacy, state.clipboardHistory, blocked)
            if (scope == "all" || scope == "stash") putStashIfAllowed(context, privacy, blocked)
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
    blocked: MutableList<String>
) {
    if (!privacy.allowReadTodos) { blocked += "todos"; return }
    put("todos", buildJsonArray {
        todos.take(40).forEach { t ->
            add(buildJsonObject {
                put("id", t.id)
                put("text", t.content.take(120))
                put("done", t.done)
            })
        }
    })
}

private fun kotlinx.serialization.json.JsonObjectBuilder.putNoteIfAllowed(
    privacy: AgentPrivacySettings,
    noteText: String,
    blocked: MutableList<String>
) {
    if (!privacy.allowReadNotes) { blocked += "note"; return }
    put("noteText", AgentLogRedactor.redact(noteText, 1200))
}

private fun kotlinx.serialization.json.JsonObjectBuilder.putClipboardIfAllowed(
    privacy: AgentPrivacySettings,
    history: List<com.example.globalminusone.data.ClipboardRecord>,
    blocked: MutableList<String>
) {
    if (!privacy.allowReadClipboard) { blocked += "clipboard"; return }
    put("clipboardCount", history.size)
    put("clipboard", buildJsonArray {
        history.take(15).forEach { c ->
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
    blocked: MutableList<String>
) {
    if (!privacy.allowReadStash) { blocked += "stash"; return }
    TransferStashStore.ensureLoaded(context)
    val stash = TransferStashStore.items.value
    put("stashCount", stash.size)
    put("stash", buildJsonArray {
        stash.take(15).forEach { s ->
            add(buildJsonObject {
                put("id", s.id)
                put("title", AgentLogRedactor.redact(s.textPayload.ifBlank { s.title }, 120))
            })
        }
    })
}
