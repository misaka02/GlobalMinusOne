package com.example.globalminusone.system.agent

import android.content.Context
import com.example.globalminusone.core.async.runCatchingCancellable
import com.example.globalminusone.data.ComponentItem
import com.example.globalminusone.data.ComponentType
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.agent.AgentToolRegistry
import com.example.globalminusone.data.agent.PendingAgentAction
import com.example.globalminusone.data.backup.WebDavSyncClient
import com.example.globalminusone.data.backup.WebDavSyncCredentialsStore
import com.example.globalminusone.data.backup.WebDavUploadOutcome
import com.example.globalminusone.data.policy.EndpointUrlPolicy
import com.example.globalminusone.data.operations.findComponent
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import java.net.URI
import java.util.Locale

internal const val POD_TARGET_STASH = "STASH"
internal const val POD_TARGET_MONITOR = "MONITOR"
internal const val POD_TARGET_BROWSER = "BROWSER"
internal const val POD_TARGET_BROWSER_PREFIX = "BROWSER:"
internal const val POD_TARGET_FILE_BROWSER = "FILE_BROWSER"

/**
 * Extra Self-Agent mutation and feature executors split out of
 * [SelfAgentMutationExecutors] and [SelfAgentActionRunner] to respect Detekt limits.
 */
internal object SelfAgentLayoutExtraExecutors {

    fun resolveAppIconCard(context: Context?, args: JsonObject, item: ComponentItem): ComponentItem {
        if (item.type != ComponentType.APP_ICON) return item
        val pkg = str(args, "packageName")
        check(pkg.isNotBlank()) { "添加 APP_ICON 卡片需要提供 packageName" }
        val explicitTitle = str(args, "title")
        val resolvedTitle = if (explicitTitle.isNotBlank()) {
            explicitTitle
        } else {
            resolveAppLabel(context, pkg) ?: pkg
        }
        return item.copy(packageName = pkg, title = resolvedTitle)
    }

    fun execMoveCard(repo: MinusOneRepository, args: JsonObject): String {
        val cardId = str(args, "cardId")
        check(cardId.isNotBlank()) { "move_card 缺少 cardId" }
        val pages = repo.state.value.pages
        val sourcePage = pages.firstOrNull { it.components.findComponent(cardId) != null }
            ?: error("未找到卡片：$cardId")
        val sourceIdx = pages.indexOfFirst { it.id == sourcePage.id }
        val targetIdx = SelfAgentUndoAndApprovalSupport.resolveBoundPageIndex(
            repo = repo,
            args = args,
            idKey = ARG_RESOLVED_TARGET_PAGE_ID,
            indexKey = "targetPageIndex",
            fallbackIndex = intArg(args, "pageIndex") ?: sourceIdx
        )
        val targetPage = pages[targetIdx]
        val targetContainerId = str(args, "targetContainerId").ifBlank { str(args, "containerId") }
            .takeIf { it.isNotBlank() }
        if (targetContainerId != null) {
            check(targetContainerId != cardId) { "不能将卡片移动到自身容器内" }
            val container = targetPage.components.findComponent(targetContainerId)
            val isContainer = container?.type == ComponentType.CONTAINER_BOX || container?.type == ComponentType.FOLDER
            check(isContainer) { "第 ${targetIdx + 1} 页未找到目标容器或文件夹：$targetContainerId" }
        }
        val moved = repo.transferComponent(
            sourcePageId = sourcePage.id,
            componentId = cardId,
            targetPageId = targetPage.id,
            targetContainerId = targetContainerId,
            copy = false
        )
        check(moved) { "移动卡片失败（布局可能已锁定或目标位置无效）" }
        val containerSuffix = if (targetContainerId != null) "的容器 $targetContainerId 内" else ""
        return "已将卡片「$cardId」移动到第 ${targetIdx + 1} 页$containerSuffix"
    }

    fun execBatchUpdateCards(
        repo: MinusOneRepository,
        args: JsonObject,
        applyEdits: (ComponentItem, JsonObject) -> ComponentItem
    ): String = runBatchUpdateCards(repo, args, applyEdits)

    fun execReorderCard(repo: MinusOneRepository, args: JsonObject): String =
        runReorderCard(repo, args)

    fun execReorderPage(repo: MinusOneRepository, args: JsonObject): String {
        val state = repo.state.value
        val pages = state.pages
        check(pages.size >= 2) { "当前仅 1 个页面，无需调整页面顺序" }
        val pageIdx = SelfAgentUndoAndApprovalSupport.resolveBoundPageIndex(
            repo, args, idKey = ARG_RESOLVED_PAGE_ID, indexKey = "pageIndex", fallbackIndex = state.currentPageIndex
        )
        val targetIdx = intArg(args, "targetPageIndex")
        if (targetIdx != null) {
            check(targetIdx in pages.indices) { "目标页码越界：$targetIdx" }
            check(repo.movePage(pageIdx, targetIdx)) { "页面调整顺序失败（布局可能已锁定或跨子面板）" }
            return "已将原第 ${pageIdx + 1} 页调整至第 ${targetIdx + 1} 页"
        }
        val dir = str(args, "direction").uppercase(Locale.ROOT)
        return when (dir) {
            "LEFT" -> {
                check(pageIdx > 0 && repo.swapPageLeft(pageIdx)) { "无法左移第 ${pageIdx + 1} 页（已是首页或已锁定）" }
                "已将原第 ${pageIdx + 1} 页左移到第 $pageIdx 页"
            }
            "RIGHT" -> {
                check(pageIdx < pages.lastIndex && repo.swapPageRight(pageIdx)) { "无法右移第 ${pageIdx + 1} 页（已是末页或已锁定）" }
                "已将原第 ${pageIdx + 1} 页右移到第 ${pageIdx + 2} 页"
            }
            else -> error("reorder_page 需要指定 targetPageIndex 或 direction (LEFT/RIGHT)")
        }
    }

    fun execDeleteTodo(repo: MinusOneRepository, args: JsonObject): String {
        val todoId = str(args, "todoId")
        check(todoId.isNotBlank()) { "delete_todo 缺少 todoId" }
        check(repo.state.value.todos.any { it.id == todoId }) { "未找到待办：$todoId" }
        check(repo.deleteTodo(todoId)) { "删除待办失败（配置未写入）" }
        check(repo.state.value.todos.none { it.id == todoId }) { "删除待办失败（配置未写入）" }
        return "已删除待办"
    }

    fun execSaveProfile(repo: MinusOneRepository, args: JsonObject): String {
        val name = str(args, "name").ifBlank { str(args, "title") }
        check(name.isNotBlank()) { "保存配置方案需要提供非空 name" }
        val desc = str(args, "description")
        val created = repo.createConfigProfile(
            name = name.take(32),
            author = "AI 管家",
            description = desc.take(120)
        )
        return "已保存配置方案「${created.name}」(ID=${created.id})"
    }

    suspend fun execWebDavUpload(
        context: Context,
        repo: MinusOneRepository,
        args: JsonObject = JsonObject(emptyMap())
    ): String {
        val versioned = WebDavSyncCredentialsStore.loadVersioned(context)
        val liveGen = versioned.generation
        val cfg = versioned.config
        WebDavUploadApprovalGuard.verifyApprovedTarget(cfg, args, liveGen)
        check(cfg.serverUrl.isNotBlank()) { "WebDAV 尚未配置服务器地址，请先在配置与备份页完成设置" }
        check(cfg.encryptionPassphrase.length >= 6) { "请先在 WebDAV 设置至少 6 位端到端加密口令" }
        val outcome = WebDavSyncClient.uploadEncryptedSnapshot(
            context, repo, cfg, expectedGeneration = liveGen
        ).getOrThrow()
        return when (outcome) {
            is WebDavUploadOutcome.Success -> "已加密上传至 WebDAV：${outcome.summary}"
            is WebDavUploadOutcome.Conflict ->
                error("远端 WebDAV 快照已被其他设备更新（存在冲突），请前往设置 > 配置与备份确认后再上传")
            is WebDavUploadOutcome.StaleConfig -> error(outcome.reason)
        }
    }

    fun execPanelPodTarget(target: String, label: String, onOpenPanelPod: (String) -> Boolean): String {
        check(onOpenPanelPod(target)) { "当前不在负一屏面板内，无法直接$label；请先呼出负一屏面板后再操作" }
        return "已$label"
    }

    fun resolveBrowserPodTarget(args: JsonObject): String {
        val url = str(args, "url")
        if (url.isBlank()) return POD_TARGET_BROWSER
        val isHttp = url.startsWith("http://", ignoreCase = true) || url.startsWith("https://", ignoreCase = true)
        check(isHttp) { "open_browser 的 url 仅支持 http:// 或 https://" }
        return POD_TARGET_BROWSER_PREFIX + url
    }

    fun describeBrowserFeatureOp(args: JsonObject): String =
        str(args, "url").let { u -> if (u.isNotBlank()) "在内置浏览器打开 $u" else "打开内置浏览器" }

    fun describeWebDavUploadStageOp(
        context: Context?,
        target: com.example.globalminusone.data.backup.WebDavTargetMetadata? = null
    ): String {
        val resolved = target ?: context?.let { ctx ->
            runCatchingCancellable { WebDavSyncCredentialsStore.loadTargetMetadataFast(ctx) }.getOrNull()
        }
        val serverUrl = resolved?.serverUrl.orEmpty().trim()
        val remotePath = resolved?.remotePath.orEmpty().trim()
        val hostLabel = if (serverUrl.isBlank()) {
            "已配置 WebDAV 服务端"
        } else {
            val host = runCatchingCancellable { URI(serverUrl).host?.takeIf { it.isNotBlank() } }.getOrNull()
                ?: EndpointUrlPolicy.formatForSafeDisplay(serverUrl).take(40)
            if (remotePath.isNotBlank()) "$host ($remotePath)" else host
        }
        return "将全量加密备份（含面板、浏览器与自定义卡片）上传至 WebDAV（$hostLabel）；远端写入不可由本地一键撤销"
    }

    fun isLocalMutableAgentAction(action: PendingAgentAction, args: JsonObject): Boolean {
        if (action.toolName != AgentToolRegistry.TOOL_INVOKE_FEATURE) return true
        val feature = str(args, "feature")
        return feature !in setOf(
            "webdav_upload", "webdav_probe",
            "open_stash_pod", "open_monitor_pod",
            "open_browser", "open_file_browser",
            "open_settings", "enter_edit"
        )
    }

    fun formatBatchSummary(
        okCount: Int,
        totalCount: Int,
        logs: List<String>,
        hasUndoSnapshot: Boolean = true
    ): String {
        val header = if (okCount in 1 until totalCount) {
            if (hasUndoSnapshot) {
                "已部分执行 $okCount/$totalCount 项，如需回退可点击一键撤销：\n"
            } else {
                "已部分执行 $okCount/$totalCount 项（无本地可撤销快照，请核对结果）：\n"
            }
        } else {
            ""
        }
        return header + logs.joinToString("\n")
    }

    fun describeExtraLayoutStageOp(op: String, pageIdx: Int, args: JsonObject): String? = when (op) {
        "add_card" -> describeAddCardStageOp(pageIdx, args)
        "batch_update_cards" -> ((args["cardIds"] as? JsonArray)?.size ?: 0).takeIf { it > 0 }?.let { "批量修改 $it 张卡片属性/样式" }
        "reorder_card" -> str(args, "cardId").takeIf { it.isNotBlank() }?.let { cid ->
            intArg(args, "targetIndex")?.let { idx -> "将卡片「$cid」调至页内第 ${idx + 1} 位" }
        }
        "move_card" -> str(args, "cardId").takeIf { it.isNotBlank() }?.let { cid ->
            val targetIdx = intArg(args, "targetPageIndex") ?: intArg(args, "pageIndex")
            val pageHint = if (targetIdx != null) "到第 ${targetIdx + 1} 页" else ""
            "移动卡片「$cid」$pageHint"
        }
        "reorder_page" -> describeReorderPageStageOp(args)
        else -> null
    }
}

private fun runBatchUpdateCards(
    repo: MinusOneRepository,
    args: JsonObject,
    applyEdits: (ComponentItem, JsonObject) -> ComponentItem
): String {
    val ids = (args["cardIds"] as? JsonArray)
        ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { s -> s.isNotEmpty() } }
        ?.distinct()
        .orEmpty()
    check(ids.isNotEmpty()) { "batch_update_cards 需要非空 cardIds 数组" }
    var updated = 0
    ids.forEach { cid ->
        val pages = repo.state.value.pages
        val pIdx = pages.indexOfFirst { it.components.findComponent(cid) != null }
        if (pIdx >= 0 && repo.updateComponent(pIdx, cid) { cur -> applyEdits(cur, args) }) updated++
    }
    check(updated > 0) { "批量更新卡片失败：未匹配到目标卡片或布局已锁定" }
    return "已批量更新 $updated/${ids.size} 张卡片属性"
}

private fun runReorderCard(repo: MinusOneRepository, args: JsonObject): String {
    val cardId = str(args, "cardId")
    check(cardId.isNotBlank()) { "reorder_card 缺少 cardId" }
    val targetIdx = intArg(args, "targetIndex") ?: error("reorder_card 缺少 targetIndex")
    val pages = repo.state.value.pages
    val pageIdx = pages.indexOfFirst { p -> p.components.any { it.id == cardId } }
    check(pageIdx >= 0) { "未找到顶层卡片「$cardId」（容器内卡片请先移出或用格子坐标）" }
    var finalIdx = targetIdx.coerceAtLeast(0)
    val ok = repo.updatePageConfig(pageIdx) { page ->
        val list = page.components.toMutableList()
        val curIdx = list.indexOfFirst { it.id == cardId }
        if (curIdx < 0) return@updatePageConfig page
        val moved = list.removeAt(curIdx)
        finalIdx = targetIdx.coerceIn(0, list.size)
        list.add(finalIdx, moved)
        page.copy(components = list)
    }
    check(ok) { "调整卡片顺序失败（布局可能已锁定）" }
    return "已将第 ${pageIdx + 1} 页卡片「$cardId」调至第 ${finalIdx + 1} 位"
}

private fun describeAddCardStageOp(pageIdx: Int, args: JsonObject): String? {
    val typeName = str(args, "componentType").uppercase(Locale.ROOT)
    val type = ComponentType.entries.firstOrNull { it.name == typeName } ?: return null
    val pkg = str(args, "packageName")
    if (type == ComponentType.APP_ICON && pkg.isBlank()) return null
    val defaultTitle = if (type == ComponentType.APP_ICON) pkg else type.label
    return "向第 ${pageIdx + 1} 页添加「${str(args, "title").ifBlank { defaultTitle }}」"
}

private fun describeReorderPageStageOp(args: JsonObject): String? {
    val idx = intArg(args, "pageIndex")
    val pageText = if (idx != null) "第 ${idx + 1} 页" else "当前页"
    val targetIdx = intArg(args, "targetPageIndex")
    val dir = str(args, "direction").uppercase(Locale.ROOT)
    return when {
        targetIdx != null -> "将$pageText 调整至第 ${targetIdx + 1} 页"
        dir == "LEFT" -> "将$pageText 左移一页"
        dir == "RIGHT" -> "将$pageText 右移一页"
        else -> null
    }
}

internal fun isLocalMutableAgentAction(action: PendingAgentAction, args: JsonObject): Boolean =
    SelfAgentLayoutExtraExecutors.isLocalMutableAgentAction(action, args)

internal fun execAgentProfileAction(repo: MinusOneRepository, args: JsonObject): String {
    val op = str(args, "operation").lowercase(Locale.ROOT).ifBlank { "apply" }
    val pid = str(args, "profileId")
    val targetId = repo.state.value.profiles.firstOrNull { it.id == pid || it.name == pid }?.id ?: pid
    return when (op) {
        "save" -> SelfAgentLayoutExtraExecutors.execSaveProfile(repo, args)
        "delete" -> {
            check(repo.deleteConfigProfile(targetId)) { "删除方案失败（可能处于锁定状态或方案不存在）" }
            "已删除配置方案"
        }
        "apply" -> {
            check(repo.applyConfigProfile(targetId)) { "应用方案失败（可能处于锁定状态）" }
            "已应用配置方案"
        }
        else -> error("不支持的方案操作：$op")
    }
}

private fun resolveAppLabel(context: Context?, packageName: String): String? {
    val pm = context?.packageManager ?: return null
    return runCatchingCancellable {
        val info = pm.getApplicationInfo(packageName, 0)
        pm.getApplicationLabel(info).toString().trim().takeIf { it.isNotEmpty() }
    }.getOrNull()
}

private fun str(obj: JsonObject, key: String): String =
    (obj[key] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()

private fun intArg(obj: JsonObject, key: String): Int? =
    (obj[key] as? JsonPrimitive)?.intOrNull
