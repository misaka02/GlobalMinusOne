package com.example.globalminusone.system.agent

import android.content.Context
import com.example.globalminusone.data.ComponentType
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.agent.AgentSafetyTier
import com.example.globalminusone.data.agent.AgentToolRegistry
import com.example.globalminusone.data.agent.PendingAgentAction
import com.example.globalminusone.data.customcard.CustomCardPackageStore
import com.example.globalminusone.data.customcard.StagedCustomCardPackage
import com.example.globalminusone.data.policy.ScenarioSystemCondition
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import java.util.Locale
import java.util.UUID

internal data class AgentActionStagingResult(
    val toolOutputJson: String,
    val pendingAction: PendingAgentAction? = null
)

/** Validates and stages Tier 1 / Tier 2 self-mutations into confirmable [PendingAgentAction] plans. */
internal object SelfAgentWriteTools {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    fun stageWriteAction(
        context: Context,
        repository: MinusOneRepository,
        toolName: String,
        args: JsonObject
    ): AgentActionStagingResult {
        val spec = AgentToolRegistry.findSpec(toolName)
            ?: return AgentActionStagingResult("{\"error\":\"工具不在白名单内：$toolName\"}")
        return when (toolName) {
            AgentToolRegistry.TOOL_MANAGE_CONTENT -> stageContentAction(args, spec.tier)
            AgentToolRegistry.TOOL_UPDATE_LAYOUT -> stageLayoutAction(repository, args, spec.tier)
            AgentToolRegistry.TOOL_MANAGE_SCENARIO -> stageScenarioAction(repository, args, spec.tier)
            AgentToolRegistry.TOOL_BUILD_CUSTOM_CARD -> stageCustomCardAction(context, repository, args, spec.tier)
            AgentToolRegistry.TOOL_INVOKE_FEATURE -> stageFeatureAction(args, spec.tier)
            AgentToolRegistry.TOOL_DELETE_ITEM -> stageDeleteAction(args, spec.tier)
            AgentToolRegistry.TOOL_APPLY_PROFILE -> stageProfileAction(repository, args, spec.tier)
            else -> AgentActionStagingResult("{\"error\":\"未知写入工具：$toolName\"}")
        }
    }

    private fun stageContentAction(args: JsonObject, tier: AgentSafetyTier): AgentActionStagingResult {
        val op = str(args, "operation")
        val text = str(args, "text")
        val summary = when (op) {
            "add_todo" -> if (text.isBlank()) return err("add_todo 需要非空 text") else "新增待办：「${text.take(40)}」"
            "toggle_todo" -> if (str(args, "todoId").isBlank()) return err("toggle_todo 需要 todoId") else "切换待办完成状态"
            "set_note" -> "覆盖更新便签正文 (${text.length} 字)"
            "append_note" -> if (text.isBlank()) return err("append_note 需要非空 text") else "向便签追加「${text.take(40)}」"
            "clear_unpinned" -> "清空未置顶剪贴板与中转站"
            else -> return err("不支持的 operation：$op")
        }
        return staged(AgentToolRegistry.TOOL_MANAGE_CONTENT, "工作区内容变更", summary, tier, args)
    }

    private fun stageLayoutAction(repo: MinusOneRepository, args: JsonObject, tier: AgentSafetyTier): AgentActionStagingResult {
        val op = str(args, "operation")
        val pageIdx = args["pageIndex"]?.jsonPrimitive?.intOrNull ?: repo.state.value.currentPageIndex
        val summary = when (op) {
            "add_card" -> {
                val typeName = str(args, "componentType").uppercase(Locale.ROOT)
                val type = ComponentType.entries.firstOrNull { it.name == typeName } ?: return err("未知 ComponentType：$typeName")
                "向第 ${pageIdx + 1} 页添加「${str(args, "title").ifBlank { type.label }}」"
            }
            "update_page" -> "更新第 ${pageIdx + 1} 页排版参数"
            "update_theme" -> "更新面板主题视觉参数"
            "update_trigger" -> "更新侧滑触发区灵敏度/宽度"
            else -> return err("不支持的 operation：$op")
        }
        return staged(AgentToolRegistry.TOOL_UPDATE_LAYOUT, "面板结构调整", summary, tier, args)
    }

    private fun stageScenarioAction(repo: MinusOneRepository, args: JsonObject, tier: AgentSafetyTier): AgentActionStagingResult {
        val op = str(args, "operation")
        val pkg = str(args, "packageName").ifBlank { "*" }
        val condName = str(args, "condition").uppercase(Locale.ROOT)
        val cond = ScenarioSystemCondition.entries.firstOrNull { it.name == condName } ?: ScenarioSystemCondition.ANY
        val label = str(args, "appLabel").ifBlank { if (pkg == "*") cond.label else pkg }
        val summary = when (op) {
            "upsert" -> "设置情景规则「$label」(条件=${cond.label})"
            "set_enabled" -> "${if (args["enabled"]?.jsonPrimitive?.booleanOrNull == true) "启用" else "停用"}情景「$label」"
            "remove" -> "删除情景规则「$pkg」"
            else -> return err("不支持的情景 operation：$op")
        }
        val targetId = str(args, "targetPageId").let { raw ->
            if (raw.equals("current", true)) repo.state.value.pages.getOrNull(repo.state.value.currentPageIndex)?.id.orEmpty() else raw
        }
        val normalizedArgs = JsonObject(
            args + mapOf("packageName" to json.parseToJsonElement("\"$pkg\"")) +
                if (targetId.isNotBlank()) mapOf("resolvedPageId" to json.parseToJsonElement("\"$targetId\"")) else emptyMap()
        )
        return staged(AgentToolRegistry.TOOL_MANAGE_SCENARIO, "情景规则变更", summary, tier, normalizedArgs)
    }

    private fun stageCustomCardAction(
        context: Context,
        repo: MinusOneRepository,
        args: JsonObject,
        tier: AgentSafetyTier
    ): AgentActionStagingResult {
        val code = str(args, "code")
        if (code.isBlank()) return err("code 不能为空")
        val format = str(args, "format").lowercase(Locale.ROOT)
        val fileName = str(args, "fileName").ifBlank {
            val looksHtml = format == "html" || code.contains("<html", true) || code.contains("gmo-manifest", true)
            if (looksHtml) "agent_card.html" else "agent_card.json"
        }
        val inspected = CustomCardPackageStore.forAppFilesDir(context.filesDir)
            .inspectPackage(code.toByteArray(Charsets.UTF_8), fileName)
        val stagedPkg: StagedCustomCardPackage = inspected.getOrElse { failure ->
            return AgentActionStagingResult("{\"valid\":false,\"error\":${jsonString(failure.message ?: "自定义卡片校验未通过")}}")
        }
        val rawPage = str(args, "targetPageId")
        val targetPageId = when {
            rawPage.equals("current", true) || rawPage.isBlank() -> repo.state.value.pages.getOrNull(repo.state.value.currentPageIndex)?.id
            else -> repo.state.value.pages.firstOrNull { it.id == rawPage }?.id
        }
        val permText = stagedPkg.manifest.permissions.ifEmpty { listOf("无") }.joinToString()
        val action = PendingAgentAction(
            actionId = UUID.randomUUID().toString(),
            toolName = AgentToolRegistry.TOOL_BUILD_CUSTOM_CARD,
            title = "安装自定义卡片「${stagedPkg.manifest.name}」",
            summary = "ID=${stagedPkg.manifest.id} · ${stagedPkg.manifest.runtime.label} · 权限=$permText",
            tier = tier,
            argumentsJson = args.toString(),
            stagedCustomCard = stagedPkg,
            targetPageId = targetPageId
        )
        val out = "{\"valid\":true,\"cardId\":${jsonString(stagedPkg.manifest.id)}," +
            "\"name\":${jsonString(stagedPkg.manifest.name)},\"awaitingUserConfirmation\":true}"
        return AgentActionStagingResult(out, action)
    }

    private fun stageFeatureAction(args: JsonObject, tier: AgentSafetyTier): AgentActionStagingResult {
        val feature = str(args, "feature")
        val desc = when (feature) {
            "switch_page" -> "切换负一屏到第 ${(args["pageIndex"]?.jsonPrimitive?.intOrNull ?: 0) + 1} 页"
            "enter_edit" -> "打开负一屏并进入布局编辑模式"
            "open_stash_pod" -> "弹出中转站浮舱"
            "open_monitor_pod" -> "弹出实时监控浮舱"
            "open_settings" -> "打开主设置界面 (${str(args, "settingsScreen").ifBlank { "OVERVIEW" }})"
            "webdav_probe" -> "检测当前 WebDAV 配置与远端连接状态"
            else -> return err("不支持的功能 feature：$feature")
        }
        return staged(AgentToolRegistry.TOOL_INVOKE_FEATURE, "调用负一屏功能", desc, tier, args)
    }

    private fun stageDeleteAction(args: JsonObject, tier: AgentSafetyTier): AgentActionStagingResult {
        val target = str(args, "target")
        val desc = when (target) {
            "page" -> "永久删除第 ${(args["pageIndex"]?.jsonPrimitive?.intOrNull ?: 0) + 1} 页"
            "sub_panel" -> "永久删除子面板 (${str(args, "id")})"
            "custom_card" -> "卸载自定义卡片 (${str(args, "id")})"
            else -> return err("不支持的删除目标：$target")
        }
        return staged(AgentToolRegistry.TOOL_DELETE_ITEM, "高风险删除确认", desc, tier, args)
    }

    private fun stageProfileAction(repo: MinusOneRepository, args: JsonObject, tier: AgentSafetyTier): AgentActionStagingResult {
        val pid = str(args, "profileId")
        val profile = repo.state.value.profiles.firstOrNull { it.id == pid || it.name == pid } ?: return err("未找到方案：$pid")
        return staged(AgentToolRegistry.TOOL_APPLY_PROFILE, "切换配置方案", "应用方案「${profile.name}」并替换当前页面", tier, args)
    }

    private fun staged(tool: String, title: String, summary: String, tier: AgentSafetyTier, args: JsonObject) =
        AgentActionStagingResult(
            "{\"staged\":true,\"summary\":${jsonString(summary)},\"awaitingUserConfirmation\":true}",
            PendingAgentAction(UUID.randomUUID().toString(), tool, title, summary, tier, args.toString())
        )

    private fun err(msg: String) = AgentActionStagingResult("{\"error\":${jsonString(msg)}}")
    private fun str(obj: JsonObject, key: String): String = obj[key]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
    private fun jsonString(value: String): String = "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n") + "\""
}
