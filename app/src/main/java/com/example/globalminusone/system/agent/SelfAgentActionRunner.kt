package com.example.globalminusone.system.agent

import android.content.Context
import com.example.globalminusone.data.ComponentItem
import com.example.globalminusone.data.ComponentType
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.PageLayoutType
import com.example.globalminusone.data.ScenarioModeItem
import com.example.globalminusone.data.agent.AgentDeletedCardBackup
import com.example.globalminusone.data.agent.AgentToolRegistry
import com.example.globalminusone.data.agent.AgentUndoSnapshot
import com.example.globalminusone.data.agent.PendingAgentAction
import com.example.globalminusone.data.backup.WebDavSyncClient
import com.example.globalminusone.data.backup.WebDavSyncCredentialsStore
import com.example.globalminusone.data.customcard.CustomCardPackageStore
import com.example.globalminusone.data.diagnostics.AppRuntimeLogStore
import com.example.globalminusone.data.diagnostics.RuntimeLogCategory
import com.example.globalminusone.data.policy.ScenarioSystemCondition
import com.example.globalminusone.data.storage.TransferStashKind
import com.example.globalminusone.data.storage.TransferStashOperations
import com.example.globalminusone.data.storage.TransferStashStore
import com.example.globalminusone.system.AppAndIntentLauncher
import com.example.globalminusone.system.PanelVisibilityRequestsOwner
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.security.MessageDigest
import java.util.Locale

internal data class AgentBatchCommitResult(
    val succeededCount: Int,
    val summary: String,
    val undoSnapshot: AgentUndoSnapshot?
)

/** Executes user-confirmed Tier 1 / Tier 2 actions and manages 1-tap Undo state snapshots. */
internal object SelfAgentActionRunner {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    suspend fun executeConfirmedBatch(
        context: Context,
        repository: MinusOneRepository,
        actions: List<PendingAgentAction>,
        onOpenPanelPod: (String) -> Unit
    ): AgentBatchCommitResult {
        val preState = repository.state.value
        val wasLocked = preState.advancedConfig.layoutLocked
        val preSnapshot = repository.exportConfigCode()
        val parsedArgs = actions.map { action ->
            runCatching { json.parseToJsonElement(action.argumentsJson).jsonObject }.getOrNull() ?: JsonObject(emptyMap())
        }
        val (preStash, preStashFiles) = captureStashSnapshotIfNeeded(context, actions, parsedArgs)
        val existingIdsBefore = runCatching {
            CustomCardPackageStore.forAppFilesDir(context.filesDir).listInstalled().map { it.manifest.id }.toSet()
        }.getOrDefault(emptySet())
        val preCardBackups = captureCardBackupsIfNeeded(context, actions, parsedArgs, existingIdsBefore)
        var installedCardToRemove: String? = null
        val logs = mutableListOf<String>()
        var okCount = 0
        actions.forEachIndexed { idx, action ->
            val args = parsedArgs[idx]
            val res = runCatching { applySingleAction(context, repository, action, args, onOpenPanelPod) }
            if (res.isSuccess) {
                okCount++
                logs += res.getOrThrow()
                if (action.toolName == AgentToolRegistry.TOOL_BUILD_CUSTOM_CARD) {
                    val cardId = action.stagedCustomCard?.manifest?.id
                    if (!cardId.isNullOrBlank() && cardId !in existingIdsBefore) {
                        installedCardToRemove = cardId
                    }
                }
            } else {
                logs += "失败(${action.title}): ${res.exceptionOrNull()?.message ?: "未知错误"}"
            }
        }
        val undo = if (okCount > 0 && preSnapshot.isNotBlank()) {
            AgentUndoSnapshot(
                description = logs.firstOrNull().orEmpty(),
                preMutationConfigJson = preSnapshot,
                installedCardIdToRemove = installedCardToRemove,
                hadPreviousLayoutLock = wasLocked,
                postMutationConfigHash = sha256Hex(repository.exportConfigCode()),
                preTransferStashJson = preStash,
                preTransferStashFiles = preStashFiles,
                deletedCards = preCardBackups
            )
        } else null
        AppRuntimeLogStore.info(RuntimeLogCategory.AI_AGENT, "BATCH_APPLIED", "已确认执行 $okCount/${actions.size} 项操作")
        return AgentBatchCommitResult(okCount, logs.joinToString("\n"), undo)
    }

    fun undoSnapshot(context: Context, repository: MinusOneRepository, snapshot: AgentUndoSnapshot): Result<String> {
        if (snapshot.postMutationConfigHash.isNotBlank() &&
            sha256Hex(repository.exportConfigCode()) != snapshot.postMutationConfigHash
        ) {
            return Result.failure(IllegalStateException("检测到执行后有新的面板或设置修改，已取消撤销以避免覆盖最新配置"))
        }
        val hadLock = repository.state.value.advancedConfig.layoutLocked
        if (hadLock) repository.setLayoutLocked(false)
        val res = repository.importConfigCodeResult(snapshot.preMutationConfigJson)
        if (snapshot.hadPreviousLayoutLock && res.isSuccess) repository.setLayoutLocked(true)
        if (res.isSuccess) {
            snapshot.preTransferStashFiles.forEach { (path, bytes) ->
                runCatching { File(path).apply { parentFile?.mkdirs() }.writeBytes(bytes) }
            }
            snapshot.preTransferStashJson?.let { raw ->
                runCatching { TransferStashStore.restoreEncodedSnapshot(context, raw) }
            }
            if (snapshot.deletedCards.isNotEmpty()) {
                restoreDeletedCardBackups(context, snapshot.deletedCards)
            }
            if (!snapshot.installedCardIdToRemove.isNullOrBlank()) {
                runCatching {
                    CustomCardPackageStore.forAppFilesDir(context.filesDir).deleteCard(snapshot.installedCardIdToRemove)
                }
            }
        }
        return if (res.isSuccess) {
            AppRuntimeLogStore.info(RuntimeLogCategory.AI_AGENT, "UNDO_OK", "已撤销：${snapshot.description}")
            Result.success("已恢复到执行前的面板与设置快照")
        } else {
            Result.failure(res.exceptionOrNull() ?: IllegalStateException("撤销恢复失败"))
        }
    }

    private suspend fun applySingleAction(
        context: Context,
        repo: MinusOneRepository,
        action: PendingAgentAction,
        args: JsonObject,
        onOpenPanelPod: (String) -> Unit
    ): String = when (action.toolName) {
        AgentToolRegistry.TOOL_MANAGE_CONTENT -> applyContentAction(context, repo, args)
        AgentToolRegistry.TOOL_UPDATE_LAYOUT -> applyLayoutAction(repo, args)
        AgentToolRegistry.TOOL_MANAGE_SCENARIO -> applyScenarioAction(repo, args)
        AgentToolRegistry.TOOL_BUILD_CUSTOM_CARD -> applyCustomCardInstall(context, repo, action)
        AgentToolRegistry.TOOL_INVOKE_FEATURE -> applyFeatureAction(context, repo, args, onOpenPanelPod)
        AgentToolRegistry.TOOL_DELETE_ITEM -> applyDeleteAction(context, repo, args)
        AgentToolRegistry.TOOL_APPLY_PROFILE -> {
            val pid = str(args, "profileId")
            val targetId = repo.state.value.profiles.firstOrNull { it.id == pid || it.name == pid }?.id ?: pid
            check(repo.applyConfigProfile(targetId)) { "应用方案失败（可能处于锁定状态）" }
            "已应用配置方案"
        }
        else -> error("未知动作")
    }

    private fun applyContentAction(context: Context, repo: MinusOneRepository, args: JsonObject): String {
        val text = str(args, "text")
        return when (str(args, "operation")) {
            "add_todo" -> { repo.addTodo(text); "已添加待办：$text" }
            "toggle_todo" -> { repo.toggleTodo(str(args, "todoId")); "已切换待办状态" }
            "set_note" -> { repo.updateNoteText(text); "已更新便签正文" }
            "append_note" -> {
                val cur = repo.state.value.noteText
                repo.updateNoteText(if (cur.isBlank()) text else "$cur\n$text")
                "已追加便签内容"
            }
            "clear_unpinned" -> {
                repo.clearUnpinnedClipboard()
                TransferStashStore.clearUnpinned(context)
                "已清空未置顶剪贴板与中转站"
            }
            else -> error("无效内容操作")
        }
    }

    private fun applyLayoutAction(repo: MinusOneRepository, args: JsonObject): String {
        val pageIdx = (args["pageIndex"]?.jsonPrimitive?.intOrNull ?: repo.state.value.currentPageIndex)
            .coerceIn(0, (repo.state.value.pages.size - 1).coerceAtLeast(0))
        return when (str(args, "operation")) {
            "add_card" -> {
                val type = ComponentType.valueOf(str(args, "componentType").uppercase(Locale.ROOT))
                val item = ComponentItem(type = type, title = str(args, "title").ifBlank { type.label })
                repo.addComponentToPage(pageIdx, item)
                "已在第 ${pageIdx + 1} 页添加「${item.title}」"
            }
            "update_page" -> applyPageStyleUpdate(repo, pageIdx, args)
            "update_theme" -> {
                args["darkMode"]?.jsonPrimitive?.booleanOrNull?.let { repo.applyLightDarkPreset(it) }
                "已更新主题设置"
            }
            "update_trigger" -> {
                val width = args["triggerWidthDp"]?.jsonPrimitive?.intOrNull
                repo.updateTriggerConfig { cfg -> cfg.copy(touchWidthPercent = width?.coerceIn(1, 20) ?: cfg.touchWidthPercent) }
                "已更新触发区设置"
            }
            else -> error("无效布局操作")
        }
    }

    private fun applyPageStyleUpdate(repo: MinusOneRepository, pageIdx: Int, args: JsonObject): String {
        val layout = str(args, "layoutType").uppercase(Locale.ROOT).let { n -> PageLayoutType.entries.firstOrNull { it.name == n } }
        val cols = args["gridColumns"]?.jsonPrimitive?.intOrNull
        val gap = args["gridItemGapDp"]?.jsonPrimitive?.intOrNull
        val rowGap = args["gridRowGapDp"]?.jsonPrimitive?.intOrNull
        val title = str(args, "title")
        layout?.let { repo.setPageLayoutType(pageIdx, it) }
        if (gap != null || rowGap != null || cols != null) {
            repo.updatePageGridStyle(
                pageIdx,
                itemGapDp = gap,
                columnCount = cols?.coerceIn(2, 8),
                rowGapDp = rowGap
            )
        }
        if (title.isNotBlank()) repo.updatePageConfig(pageIdx) { p -> p.copy(name = title.take(24)) }
        return "已更新第 ${pageIdx + 1} 页排版"
    }

    private fun applyScenarioAction(repo: MinusOneRepository, args: JsonObject): String {
        val op = str(args, "operation")
        val pkg = str(args, "packageName").ifBlank { "*" }
        val condName = str(args, "condition").uppercase(Locale.ROOT)
        val cond = ScenarioSystemCondition.entries.firstOrNull { it.name == condName } ?: ScenarioSystemCondition.ANY
        repo.updateAdvancedConfig { adv ->
            val current = adv.scenarioModes.toMutableList()
            val idx = current.indexOfFirst { it.packageName == pkg && it.systemCondition == cond }
            mutateScenarioList(current, idx, op, pkg, cond, repo, args)
            adv.copy(scenarioModes = current)
        }
        return "已更新情景规则"
    }

    private fun mutateScenarioList(
        current: MutableList<ScenarioModeItem>,
        idx: Int,
        op: String,
        pkg: String,
        cond: ScenarioSystemCondition,
        repo: MinusOneRepository,
        args: JsonObject
    ) {
        if (op == "remove") {
            if (idx >= 0) current.removeAt(idx)
            return
        }
        if (op == "set_enabled" && idx >= 0) {
            current[idx] = current[idx].copy(enabled = args["enabled"]?.jsonPrimitive?.booleanOrNull ?: true)
            return
        }
        if (op == "upsert") {
            val rawPage = str(args, "resolvedPageId").ifBlank { str(args, "targetPageId") }
            val resolvedPage = if (rawPage == "current") {
                repo.state.value.pages.getOrNull(repo.state.value.currentPageIndex)?.id.orEmpty()
            } else rawPage
            val item = ScenarioModeItem(
                packageName = pkg,
                appLabel = str(args, "appLabel").ifBlank { if (pkg == "*") cond.label else pkg },
                volumePercent = args["volumePercent"]?.jsonPrimitive?.intOrNull ?: -1,
                brightnessPercent = args["brightnessPercent"]?.jsonPrimitive?.intOrNull ?: -1,
                enabled = args["enabled"]?.jsonPrimitive?.booleanOrNull ?: true,
                targetPageId = resolvedPage,
                systemCondition = cond
            )
            if (idx >= 0) current[idx] = item else current += item
        }
    }

    private fun applyCustomCardInstall(context: Context, repo: MinusOneRepository, action: PendingAgentAction): String {
        val pkg = action.stagedCustomCard ?: error("缺少已校验卡片包")
        val installed = CustomCardPackageStore.forAppFilesDir(context.filesDir).commitImport(pkg).getOrThrow()
        val pageId = action.targetPageId
        val targetIdx = if (pageId != null) repo.state.value.pages.indexOfFirst { it.id == pageId }.takeIf { it >= 0 } else null
        val pageIdx = targetIdx ?: repo.state.value.currentPageIndex
        val item = ComponentItem(
            type = ComponentType.CUSTOM_CARD,
            title = installed.manifest.name,
            customCardId = installed.manifest.id,
            w = installed.manifest.defaultW,
            h = installed.manifest.defaultH
        )
        repo.addComponentToPage(pageIdx, item)
        return "已安装自定义卡片「${installed.manifest.name}」并添加到第 ${pageIdx + 1} 页"
    }

    private suspend fun applyFeatureAction(
        context: Context,
        repo: MinusOneRepository,
        args: JsonObject,
        onOpenPanelPod: (String) -> Unit
    ): String = when (str(args, "feature")) {
        "switch_page" -> {
            val idx = args["pageIndex"]?.jsonPrimitive?.intOrNull ?: 0
            repo.setCurrentPageIndex(idx)
            "已切换到第 ${idx + 1} 页"
        }
        "enter_edit" -> {
            check(repo.setEditMode(true)) { "请先解锁布局再进入编辑" }
            (context.applicationContext as? PanelVisibilityRequestsOwner)?.panelVisibilityRequests?.open(context)
            "已打开负一屏并进入编辑模式"
        }
        "open_stash_pod" -> { onOpenPanelPod("STASH"); "已触发中转站浮舱" }
        "open_monitor_pod" -> { onOpenPanelPod("MONITOR"); "已触发实时监控浮舱" }
        "open_settings" -> {
            AppAndIntentLauncher.launchMainSettings(context, str(args, "settingsScreen").ifBlank { "MAIN" })
            "已跳转目标设置页面"
        }
        "webdav_probe" -> {
            val cfg = WebDavSyncCredentialsStore.load(context)
            if (cfg.serverUrl.isBlank()) "WebDAV 尚未配置服务器地址"
            else {
                WebDavSyncClient.downloadAndPreviewSnapshot(context, repo, cfg).fold(
                    onSuccess = { "WebDAV 远端快照可读 (${it.backup.payload.state.pages.size} 页)" },
                    onFailure = { "WebDAV 预检结果：${it.message}" }
                )
            }
        }
        else -> error("未知功能")
    }

    private fun applyDeleteAction(context: Context, repo: MinusOneRepository, args: JsonObject): String = when (str(args, "target")) {
        "page" -> {
            val idx = args["pageIndex"]?.jsonPrimitive?.intOrNull ?: error("缺少 pageIndex")
            check(repo.deletePage(idx)) { "删除页面失败（可能锁定或仅剩最后一页）" }
            "已删除第 ${idx + 1} 页"
        }
        "sub_panel" -> {
            val id = str(args, "id")
            check(repo.deleteSubPanel(id)) { "删除子面板失败：$id" }
            "已删除子面板"
        }
        "custom_card" -> {
            val id = str(args, "id")
            check(CustomCardPackageStore.forAppFilesDir(context.filesDir).deleteCard(id)) { "卸载自定义卡片失败：$id" }
            "已卸载自定义卡片"
        }
        else -> error("未知删除目标")
    }

    private fun str(obj: JsonObject, key: String): String = obj[key]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
}

private fun captureStashSnapshotIfNeeded(
    context: Context,
    actions: List<PendingAgentAction>,
    parsedArgs: List<JsonObject>
): Pair<String?, Map<String, ByteArray>> {
    val touchesStash = actions.indices.any { idx ->
        actions[idx].toolName == AgentToolRegistry.TOOL_MANAGE_CONTENT &&
            parsedArgs[idx]["operation"]?.jsonPrimitive?.contentOrNull?.trim() == "clear_unpinned"
    }
    if (!touchesStash) return null to emptyMap()
    return runCatching {
        TransferStashStore.ensureLoaded(context)
        val cacheRoot = TransferStashStore.stashCacheDir(context).canonicalFile
        val cachedFiles = mutableMapOf<String, ByteArray>()
        val restorable = TransferStashStore.items.value.filter { item ->
            if (item.kind == TransferStashKind.TEXT) {
                true
            } else {
                val file = item.localCachePath.takeIf { it.isNotBlank() }?.let { runCatching { File(it).canonicalFile }.getOrNull() }
                val insideStash = file != null && file.parentFile == cacheRoot && file.isFile
                if (insideStash && file != null) cachedFiles[file.absolutePath] = file.readBytes()
                insideStash
            }
        }
        TransferStashOperations.encode(restorable) to cachedFiles.toMap()
    }.getOrDefault(null to emptyMap())
}

private fun captureCardBackupsIfNeeded(
    context: Context,
    actions: List<PendingAgentAction>,
    parsedArgs: List<JsonObject>,
    existingIds: Set<String>
): List<AgentDeletedCardBackup> {
    val ids = actions.indices.mapNotNull { idx ->
        val action = actions[idx]
        when {
            action.toolName == AgentToolRegistry.TOOL_DELETE_ITEM &&
                parsedArgs[idx]["target"]?.jsonPrimitive?.contentOrNull?.trim() == "custom_card" ->
                parsedArgs[idx]["id"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotBlank() }
            action.toolName == AgentToolRegistry.TOOL_BUILD_CUSTOM_CARD ->
                action.stagedCustomCard?.manifest?.id?.takeIf { it in existingIds }
            else -> null
        }
    }.distinct()
    if (ids.isEmpty()) return emptyList()
    val store = CustomCardPackageStore.forAppFilesDir(context.filesDir)
    val records = store.listInstalled().associateBy { it.manifest.id }
    return ids.mapNotNull { id ->
        val zip = store.exportCardZipBytes(id).getOrNull() ?: return@mapNotNull null
        val meta = records[id]?.meta
        AgentDeletedCardBackup(
            cardId = id,
            zipBytes = zip,
            storage = store.readStorage(id),
            enabled = meta?.enabled ?: true,
            revokedPermissions = meta?.revokedPermissions ?: emptyList()
        )
    }
}

private fun restoreDeletedCardBackups(context: Context, backups: List<AgentDeletedCardBackup>) {
    val store = CustomCardPackageStore.forAppFilesDir(context.filesDir)
    backups.forEach { backup ->
        runCatching {
            store.inspectPackage(backup.zipBytes, "${backup.cardId}.zip").onSuccess { staged ->
                store.commitImport(staged)
                if (backup.storage.isNotEmpty()) store.writeStorage(backup.cardId, backup.storage)
                store.updateInstallMeta(backup.cardId) { meta ->
                    meta.copy(enabled = backup.enabled, revokedPermissions = backup.revokedPermissions)
                }
            }
        }
    }
}

private fun sha256Hex(raw: String): String =
    MessageDigest.getInstance("SHA-256").digest(raw.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(Locale.ROOT, it) }
