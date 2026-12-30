package com.example.globalminusone.system.agent

import android.content.Context
import com.example.globalminusone.core.async.runCatchingCancellable
import com.example.globalminusone.data.ComponentType
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.agent.AgentSafetyTier
import com.example.globalminusone.data.agent.AgentToolRegistry
import com.example.globalminusone.data.agent.PendingAgentAction
import com.example.globalminusone.data.customcard.CustomCardPackageStore
import com.example.globalminusone.data.customcard.StagedCustomCardPackage
import com.example.globalminusone.data.policy.ScenarioSystemCondition
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import java.io.File
import java.util.Locale
import java.util.UUID

internal data class AgentActionStagingResult(
    val toolOutputJson: String,
    val pendingAction: PendingAgentAction? = null
)

/** Validates and stages Tier 1 / Tier 2 self-mutations into confirmable [PendingAgentAction] plans. */
internal object SelfAgentWriteTools {
    fun stageWriteAction(
        context: Context,
        repository: MinusOneRepository,
        toolName: String,
        args: JsonObject,
        stagedUnlocksLayout: Boolean = false
    ): AgentActionStagingResult = stageWriteAction(context.filesDir, repository, toolName, args, context, stagedUnlocksLayout)

    fun stageWriteAction(
        filesDir: File,
        repository: MinusOneRepository,
        toolName: String,
        args: JsonObject,
        context: Context? = null,
        stagedUnlocksLayout: Boolean = false
    ): AgentActionStagingResult {
        val spec = AgentToolRegistry.findSpec(toolName)
            ?: return err("工具不在白名单内：$toolName")
        return when (toolName) {
            AgentToolRegistry.TOOL_MANAGE_CONTENT -> stageContentAction(args, spec.tier)
            AgentToolRegistry.TOOL_UPDATE_LAYOUT -> stageLayoutAction(repository, args, spec.tier, stagedUnlocksLayout)
            AgentToolRegistry.TOOL_UPDATE_SETTINGS -> stageSettingsAction(args, spec.tier)
            AgentToolRegistry.TOOL_MANAGE_SCENARIO -> stageScenarioAction(repository, args, spec.tier)
            AgentToolRegistry.TOOL_BUILD_CUSTOM_CARD -> stageCustomCardAction(filesDir, repository, args, spec.tier)
            AgentToolRegistry.TOOL_INVOKE_FEATURE -> stageFeatureAction(args, spec.tier, context)
            AgentToolRegistry.TOOL_DELETE_ITEM -> stageDeleteAction(repository, args, spec.tier, stagedUnlocksLayout)
            AgentToolRegistry.TOOL_APPLY_PROFILE -> stageProfileAction(repository, args, spec.tier)
            else -> err("未知写入工具：$toolName")
        }
    }

    private fun stageContentAction(args: JsonObject, tier: AgentSafetyTier): AgentActionStagingResult {
        val op = str(args, "operation")
        val text = str(args, "text")
        val summary = when (op) {
            "add_todo" -> if (text.isBlank()) return err("add_todo 需要非空 text") else "新增待办：「${text.take(40)}」"
            "toggle_todo" -> if (str(args, "todoId").isBlank()) return err("toggle_todo 需要 todoId") else "切换待办完成状态"
            "delete_todo" -> if (str(args, "todoId").isBlank()) return err("delete_todo 需要 todoId") else "删除指定待办"
            "set_note" -> "覆盖更新便签正文 (${text.length} 字)"
            "append_note" -> if (text.isBlank()) return err("append_note 需要非空 text") else "向便签追加「${text.take(40)}」"
            "clear_unpinned" -> "清空未置顶剪贴板与中转站"
            else -> return err("不支持的 operation：$op")
        }
        return staged(AgentToolRegistry.TOOL_MANAGE_CONTENT, "工作区内容变更", summary, tier, args)
    }

    private fun stageLayoutAction(
        repo: MinusOneRepository,
        args: JsonObject,
        tier: AgentSafetyTier,
        stagedUnlocksLayout: Boolean
    ): AgentActionStagingResult {
        val op = str(args, "operation")
        if (op != "update_theme" && op != "update_trigger" &&
            repo.state.value.advancedConfig.layoutLocked && !stagedUnlocksLayout
        ) {
            return err("当前已开启「布局锁定」，请先在同一轮调用 update_app_settings(section=\"advanced\", patch={\"layoutLocked\":false}) 或让用户解锁")
        }
        val pageIdx = intArg(args, "pageIndex") ?: repo.state.value.currentPageIndex
        val summary = describeLayoutStageOp(op, pageIdx, args) ?: return err("无效或缺少参数的布局操作：$op")
        val boundArgs = when (op) {
            "move_card", "reorder_page" -> SelfAgentUndoAndApprovalSupport.attachStablePageBindings(repo, args, includeTargetPage = true)
            "add_card", "update_card", "delete_card", "update_page" ->
                SelfAgentUndoAndApprovalSupport.attachStablePageBindings(repo, args, includeTargetPage = false)
            else -> args
        }
        return staged(AgentToolRegistry.TOOL_UPDATE_LAYOUT, "面板结构调整", summary, tier, boundArgs)
    }

    private fun describeLayoutStageOp(op: String, pageIdx: Int, args: JsonObject): String? = when (op) {
        "update_card" -> str(args, "cardId").takeIf { it.isNotBlank() }?.let { "修改卡片「$it」属性与位置" }
        "delete_card" -> str(args, "cardId").takeIf { it.isNotBlank() }?.let { "删除卡片「$it」" }
        "add_page" -> "新建面板页面「${str(args, "title").ifBlank { "新页面" }}」"
        "add_sub_panel" -> "新建子面板「${str(args, "title").ifBlank { "子面板" }}」"
        "update_sub_panel" -> str(args, "subPanelId").ifBlank { str(args, "id") }.takeIf { it.isNotBlank() }?.let { "修改子面板「$it」" }
        "update_page" -> "更新第 ${pageIdx + 1} 页排版参数"
        "update_theme" -> "更新面板主题视觉参数"
        "update_trigger" -> "更新侧滑触发区灵敏度/宽度"
        else -> SelfAgentLayoutExtraExecutors.describeExtraLayoutStageOp(op, pageIdx, args)
    }

    private fun stageSettingsAction(args: JsonObject, tier: AgentSafetyTier): AgentActionStagingResult {
        SelfAgentMutationExecutors.validateSettingsArgs(args)?.let { return err(it) }
        val section = str(args, "section")
        return staged(AgentToolRegistry.TOOL_UPDATE_SETTINGS, "应用设置变更", "更新 $section 分区设置", tier, args)
    }

    private fun stageScenarioAction(repo: MinusOneRepository, args: JsonObject, tier: AgentSafetyTier): AgentActionStagingResult {
        val op = str(args, "operation")
        val pkg = str(args, "packageName").ifBlank { "*" }
        val condName = str(args, "condition").uppercase(Locale.ROOT)
        val cond = ScenarioSystemCondition.entries.firstOrNull { it.name == condName } ?: ScenarioSystemCondition.ANY
        val label = str(args, "appLabel").ifBlank { if (pkg == "*") cond.label else pkg }
        val summary = when (op) {
            "upsert" -> "设置情景规则「$label」(条件=${cond.label})"
            "set_enabled" -> "${if (boolArg(args, "enabled") == true) "启用" else "停用"}情景「$label」"
            "remove" -> "删除情景规则「$pkg」"
            else -> return err("不支持的情景 operation：$op")
        }
        val targetId = str(args, "targetPageId").let { raw ->
            if (raw.equals("current", true)) repo.state.value.pages.getOrNull(repo.state.value.currentPageIndex)?.id.orEmpty() else raw
        }
        val extra = buildMap<String, kotlinx.serialization.json.JsonElement> {
            put("packageName", JsonPrimitive(pkg))
            if (targetId.isNotBlank()) put("resolvedPageId", JsonPrimitive(targetId))
        }
        val normalizedArgs = JsonObject(args + extra)
        return staged(AgentToolRegistry.TOOL_MANAGE_SCENARIO, "情景规则变更", summary, tier, normalizedArgs)
    }

    private fun stageCustomCardAction(
        filesDir: File,
        repo: MinusOneRepository,
        args: JsonObject,
        tier: AgentSafetyTier
    ): AgentActionStagingResult {
        val code = strOrJson(args, "code").ifBlank {
            if (args["manifest"] is JsonObject && (args["spec"] != null || args["html"] != null)) args.toString() else ""
        }
        if (code.isBlank()) return err("code 不能为空")
        val format = str(args, "format").lowercase(Locale.ROOT)
        val fileName = str(args, "fileName").ifBlank {
            val looksHtml = format == "html" || code.contains("<html", true) || code.contains("gmo-manifest", true)
            if (looksHtml) "agent_card.html" else "agent_card.json"
        }
        val inspected = CustomCardPackageStore.forAppFilesDir(filesDir)
            .inspectPackage(code.toByteArray(Charsets.UTF_8), fileName)
        val stagedPkg: StagedCustomCardPackage = inspected.getOrElse { failure ->
            val errJson = buildJsonObject {
                put("valid", false)
                put("error", failure.message ?: "自定义卡片校验未通过")
            }.toString()
            return AgentActionStagingResult(errJson)
        }
        val rawPage = str(args, "targetPageId")
        val targetPageId = when {
            rawPage.equals("current", true) || rawPage.isBlank() -> repo.state.value.pages.getOrNull(repo.state.value.currentPageIndex)?.id
            else -> repo.state.value.pages.firstOrNull { it.id == rawPage }?.id
        }
        val layoutLocked = repo.state.value.advancedConfig.layoutLocked
        val permText = stagedPkg.manifest.permissions.ifEmpty { listOf("无") }.joinToString()
        val lockNote = if (layoutLocked) " · 布局已锁定（确认后仅安装至卡片库）" else ""
        val action = PendingAgentAction(
            actionId = UUID.randomUUID().toString(),
            toolName = AgentToolRegistry.TOOL_BUILD_CUSTOM_CARD,
            title = "安装自定义卡片「${stagedPkg.manifest.name}」",
            summary = "ID=${stagedPkg.manifest.id} · ${stagedPkg.manifest.runtime.label} · 权限=$permText$lockNote",
            tier = tier,
            argumentsJson = args.toString(),
            stagedCustomCard = stagedPkg,
            targetPageId = targetPageId
        )
        val out = buildJsonObject {
            put("valid", true)
            put("cardId", stagedPkg.manifest.id)
            put("name", stagedPkg.manifest.name)
            put("layoutLocked", layoutLocked)
            put("awaitingUserConfirmation", true)
        }.toString()
        return AgentActionStagingResult(out, action)
    }

    private fun stageFeatureAction(
        args: JsonObject,
        tier: AgentSafetyTier,
        context: Context? = null
    ): AgentActionStagingResult {
        val feature = str(args, "feature")
        if (feature == "webdav_upload") return stageWebDavUploadFeature(args, tier, context)
        val errMsg = if (feature == "open_browser") {
            runCatchingCancellable { SelfAgentLayoutExtraExecutors.resolveBrowserPodTarget(args) }.exceptionOrNull()?.message
        } else null
        if (errMsg != null) return err(errMsg)
        val desc = when (feature) {
            "switch_page" -> "切换负一屏到第 ${(intArg(args, "pageIndex") ?: 0) + 1} 页"
            "enter_edit" -> "打开负一屏并进入布局编辑模式"
            "open_stash_pod" -> "弹出中转站浮舱"
            "open_monitor_pod" -> "弹出实时监控浮舱"
            "open_browser" -> SelfAgentLayoutExtraExecutors.describeBrowserFeatureOp(args)
            "open_file_browser" -> "打开负一屏文件浏览器"
            "open_settings" -> "打开主设置界面 (${str(args, "settingsScreen").ifBlank { "OVERVIEW" }})"
            "webdav_probe" -> "检测当前 WebDAV 配置与远端连接状态"
            else -> return err("不支持的功能 feature：$feature")
        }
        return staged(AgentToolRegistry.TOOL_INVOKE_FEATURE, "调用负一屏功能", desc, tier, args)
    }

    private fun stageWebDavUploadFeature(
        args: JsonObject,
        tier: AgentSafetyTier,
        context: Context?
    ): AgentActionStagingResult {
        val meta = loadWebDavMetaSafe(context)
        val desc = SelfAgentLayoutExtraExecutors.describeWebDavUploadStageOp(context, meta)
        val effectiveArgs = WebDavUploadApprovalGuard.attachApprovedTarget(meta, args)
        return staged(AgentToolRegistry.TOOL_INVOKE_FEATURE, "调用负一屏功能", desc, tier, effectiveArgs)
    }

    private fun stageDeleteAction(
        repo: MinusOneRepository,
        args: JsonObject,
        tier: AgentSafetyTier,
        stagedUnlocksLayout: Boolean
    ): AgentActionStagingResult {
        val target = str(args, "target")
        if ((target == "page" || target == "sub_panel") &&
            repo.state.value.advancedConfig.layoutLocked && !stagedUnlocksLayout
        ) {
            return err("当前已开启「布局锁定」，请先解锁布局后再删除页面或子面板")
        }
        val desc = when (target) {
            "page" -> "永久删除第 ${(intArg(args, "pageIndex") ?: 0) + 1} 页"
            "sub_panel" -> "永久删除子面板 (${str(args, "id")})"
            "custom_card" -> "卸载自定义卡片 (${str(args, "id")})"
            else -> return err("不支持的删除目标：$target")
        }
        val boundArgs = if (target == "page") {
            SelfAgentUndoAndApprovalSupport.attachStablePageBindings(repo, args, includeTargetPage = false)
        } else args
        return staged(AgentToolRegistry.TOOL_DELETE_ITEM, "高风险删除确认", desc, tier, boundArgs)
    }

    private fun stageProfileAction(repo: MinusOneRepository, args: JsonObject, tier: AgentSafetyTier): AgentActionStagingResult {
        val op = str(args, "operation").lowercase(Locale.ROOT).ifBlank { "apply" }
        return when (op) {
            "save" -> {
                val name = str(args, "name").ifBlank { str(args, "title") }
                if (name.isBlank()) err("save 模式需要提供非空 name")
                else staged(
                    AgentToolRegistry.TOOL_APPLY_PROFILE,
                    "保存配置方案",
                    "将当前面板页面与设置另存为方案「$name」",
                    AgentSafetyTier.WRITE_CONFIRM,
                    args
                )
            }
            "apply", "delete" -> {
                val pid = str(args, "profileId")
                val profile = repo.state.value.profiles.firstOrNull { it.id == pid || it.name == pid }
                if (profile == null) {
                    err("未找到方案：$pid")
                } else if (op == "delete") {
                    if (profile.id == repo.state.value.activeProfileId) {
                        err("无法删除当前正在使用的方案「${profile.name}」，请先切换到其他方案后再删除")
                    } else {
                        staged(
                            AgentToolRegistry.TOOL_APPLY_PROFILE,
                            "删除配置方案",
                            "永久删除方案「${profile.name}」",
                            tier,
                            args
                        )
                    }
                } else {
                    staged(
                        AgentToolRegistry.TOOL_APPLY_PROFILE,
                        "切换配置方案",
                        "应用方案「${profile.name}」并替换当前页面",
                        tier,
                        args
                    )
                }
            }
            else -> err("不支持的方案操作：$op（可选 apply/save/delete）")
        }
    }

    private fun staged(tool: String, title: String, summary: String, tier: AgentSafetyTier, args: JsonObject) =
        AgentActionStagingResult(
            buildJsonObject {
                put("staged", true)
                put("summary", summary)
                put("awaitingUserConfirmation", true)
            }.toString(),
            PendingAgentAction(UUID.randomUUID().toString(), tool, title, summary, tier, args.toString())
        )

    private fun err(msg: String) = AgentActionStagingResult(buildJsonObject { put("error", msg) }.toString())
}

private fun str(obj: JsonObject, key: String): String =
    (obj[key] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()

private fun strOrJson(obj: JsonObject, key: String): String = when (val el = obj[key]) {
    is JsonPrimitive -> el.contentOrNull?.trim().orEmpty()
    is JsonObject, is JsonArray -> el.toString()
    else -> ""
}

private fun intArg(obj: JsonObject, key: String): Int? = (obj[key] as? JsonPrimitive)?.intOrNull

private fun boolArg(obj: JsonObject, key: String): Boolean? = (obj[key] as? JsonPrimitive)?.booleanOrNull

private fun loadWebDavMetaSafe(context: Context?): com.example.globalminusone.data.backup.WebDavTargetMetadata? =
    context?.let {
        runCatchingCancellable {
            com.example.globalminusone.data.backup.WebDavSyncCredentialsStore.loadTargetMetadataFast(it)
        }.getOrNull()
    }
