package com.example.globalminusone.system.agent

import android.content.Context
import com.example.globalminusone.data.ClipboardClearResult
import com.example.globalminusone.data.ComponentItem
import com.example.globalminusone.data.ComponentType
import com.example.globalminusone.data.MinusOneRepository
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
import com.example.globalminusone.data.storage.clearUnpinnedStashSynchronously
import com.example.globalminusone.system.PanelVisibilityRequestsOwner
import kotlinx.coroutines.CancellationException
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
import java.util.UUID

internal data class AgentBatchCommitResult(
    val succeededCount: Int,
    val summary: String,
    val undoSnapshot: AgentUndoSnapshot?
)

private const val MAX_UNDO_STASH_BYTES = 16L * 1024L * 1024L
private const val MAX_UNDO_SINGLE_FILE_BYTES = 8L * 1024L * 1024L

/** Executes user-confirmed Tier 1 / Tier 2 actions and manages 1-tap Undo state snapshots. */
internal object SelfAgentActionRunner {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    fun clearUndoStashCache(context: Context, operationId: String? = null) {
        if (!operationId.isNullOrBlank()) {
            SelfAgentUndoAndApprovalSupport.clearUndoStashForOperation(context, operationId)
        } else {
            runCatching { SelfAgentUndoAndApprovalSupport.undoStashRootDir(context).deleteRecursively() }
        }
    }

    suspend fun executeConfirmedBatch(
        context: Context,
        repository: MinusOneRepository,
        actions: List<PendingAgentAction>,
        onOpenPanelPod: (String) -> Boolean
    ): AgentBatchCommitResult {
        val operationId = UUID.randomUUID().toString()
        val preState = repository.state.value
        val wasLocked = preState.advancedConfig.layoutLocked
        val preKeepAlive = com.example.globalminusone.system.accessibility.AccessibilityKeepAliveStore.isEnabled(context)
        val preSnapshot = repository.exportConfigCode()
        val parsedArgs = actions.map { action ->
            runCatching { json.parseToJsonElement(action.argumentsJson).jsonObject }.getOrNull() ?: JsonObject(emptyMap())
        }
        val stashCapture = captureStashSnapshotIfNeeded(context, operationId, actions, parsedArgs)
        val existingIdsBefore = runCatching {
            CustomCardPackageStore.forAppFilesDir(context.filesDir).listInstalled().map { it.manifest.id }.toSet()
        }.getOrDefault(emptySet())
        val preCardBackups = captureCardBackupsIfNeeded(context, actions, parsedArgs, existingIdsBefore)
        val exec = BatchExecutionState(existingIdsBefore)
        actions.forEachIndexed { idx, action ->
            val args = parsedArgs[idx]
            runConfirmedBatchStep(exec, action, args) {
                applySingleAction(context, repository, action, args, onOpenPanelPod)
            }
        }
        if (stashCapture.skippedBinaryCount > 0 && exec.okCount > 0) {
            exec.logs += "（注：有 ${stashCapture.skippedBinaryCount} 个大文件超出 16 MiB 撤销缓存上限，二进制附件不可撤销）"
        }
        val postStashHash = if (stashCapture.encodedItemsJson != null) {
            runCatching {
                TransferStashStore.ensureLoaded(context)
                sha256Hex(TransferStashOperations.encode(TransferStashStore.items.value))
            }.getOrDefault("")
        } else ""
        val undo = if (exec.localMutatedCount > 0 && preSnapshot.isNotBlank()) {
            AgentUndoSnapshot(
                description = exec.logs.firstOrNull().orEmpty(),
                preMutationConfigJson = preSnapshot,
                installedCardIdsToRemove = exec.installedCardsToRemove.toList(),
                hadPreviousLayoutLock = wasLocked,
                postMutationConfigHash = sha256Hex(repository.exportConfigCode()),
                preTransferStashJson = stashCapture.encodedItemsJson,
                preTransferStashFilePaths = stashCapture.backupFilePaths,
                stashBinarySkippedCount = stashCapture.skippedBinaryCount,
                deletedCards = preCardBackups,
                preAccessibilityKeepAlive = preKeepAlive.takeIf {
                    actions.any { it.toolName == AgentToolRegistry.TOOL_UPDATE_SETTINGS }
                },
                operationId = operationId,
                postMutationStashHash = postStashHash
            )
        } else {
            if (stashCapture.backupFilePaths.isNotEmpty()) clearUndoStashCache(context, operationId)
            null
        }
        AppRuntimeLogStore.info(RuntimeLogCategory.AI_AGENT, "BATCH_APPLIED", "已确认执行 ${exec.okCount}/${actions.size} 项操作")
        val summary = SelfAgentLayoutExtraExecutors.formatBatchSummary(exec.okCount, actions.size, exec.logs, undo != null)
        return AgentBatchCommitResult(exec.okCount, summary, undo)
    }

    fun undoSnapshot(context: Context, repository: MinusOneRepository, snapshot: AgentUndoSnapshot): Result<String> {
        verifyUndoPreconditions(context, repository, snapshot)?.let { reason ->
            return Result.failure(IllegalStateException(reason))
        }
        if (!snapshot.primaryConfigRestored) {
            val hadLock = repository.state.value.advancedConfig.layoutLocked
            val unlocked = hadLock && repository.setLayoutLocked(false)
            val res = repository.importConfigCodeResult(snapshot.preMutationConfigJson)
            if (!res.isSuccess) {
                if (unlocked) repository.setLayoutLocked(true)
                return Result.failure(res.exceptionOrNull() ?: IllegalStateException("撤销恢复失败"))
            }
            if (snapshot.hadPreviousLayoutLock) repository.setLayoutLocked(true)
        }
        val secondary = SelfAgentUndoAndApprovalSupport.restoreSecondaryUndoState(context, snapshot)
        val skipNote = if (snapshot.stashBinarySkippedCount > 0) "（另有 ${snapshot.stashBinarySkippedCount} 个超大附件未在缓存内）" else ""
        return if (secondary.isComplete) {
            AppRuntimeLogStore.info(RuntimeLogCategory.AI_AGENT, "UNDO_OK", "已撤销：${snapshot.description}")
            Result.success("已恢复到执行前的面板与设置快照$skipNote")
        } else {
            val detail = secondary.failedItems.joinToString("、")
            AppRuntimeLogStore.warn(RuntimeLogCategory.AI_AGENT, "UNDO_PARTIAL", "部分恢复失败：$detail")
            val retrySnap = secondary.retrySnapshot ?: snapshot.copy(primaryConfigRestored = true)
            Result.failure(
                AgentUndoPartialException("已部分恢复面板与设置快照，但以下对象未恢复（可重试撤销）：$detail$skipNote", retrySnap)
            )
        }
    }

    private fun verifyUndoPreconditions(
        context: Context, repository: MinusOneRepository, snapshot: AgentUndoSnapshot
    ): String? {
        if (!snapshot.primaryConfigRestored && snapshot.postMutationConfigHash.isNotBlank() &&
            sha256Hex(repository.exportConfigCode()) != snapshot.postMutationConfigHash
        ) {
            return "检测到执行后有新的面板或设置修改，已取消撤销以避免覆盖最新配置"
        }
        if (snapshot.preTransferStashJson != null && snapshot.postMutationStashHash.isNotBlank()) {
            TransferStashStore.ensureLoaded(context)
            val curStashHash = sha256Hex(TransferStashOperations.encode(TransferStashStore.items.value))
            if (curStashHash != snapshot.postMutationStashHash) {
                return "检测到执行后中转站已有新变更，已取消撤销以避免覆盖最新内容"
            }
        }
        return null
    }

    private suspend fun applySingleAction(
        context: Context,
        repo: MinusOneRepository,
        action: PendingAgentAction,
        args: JsonObject,
        onOpenPanelPod: (String) -> Boolean
    ): String = when (action.toolName) {
        AgentToolRegistry.TOOL_MANAGE_CONTENT -> applyContentAction(context, repo, args)
        AgentToolRegistry.TOOL_UPDATE_LAYOUT -> SelfAgentMutationExecutors.applyLayoutMutation(repo, args, context)
        AgentToolRegistry.TOOL_UPDATE_SETTINGS -> SelfAgentMutationExecutors.applySettingsMutation(context, repo, args)
        AgentToolRegistry.TOOL_MANAGE_SCENARIO -> applyScenarioAction(repo, args)
        AgentToolRegistry.TOOL_BUILD_CUSTOM_CARD -> applyCustomCardInstall(context, repo, action)
        AgentToolRegistry.TOOL_INVOKE_FEATURE -> applyFeatureAction(context, repo, args, onOpenPanelPod)
        AgentToolRegistry.TOOL_DELETE_ITEM -> applyDeleteAction(context, repo, args)
        AgentToolRegistry.TOOL_APPLY_PROFILE -> {
            if (str(args, "operation").equals("save", ignoreCase = true)) {
                SelfAgentLayoutExtraExecutors.execSaveProfile(repo, args)
            } else {
                val pid = str(args, "profileId")
                val targetId = repo.state.value.profiles.firstOrNull { it.id == pid || it.name == pid }?.id ?: pid
                check(repo.applyConfigProfile(targetId)) { "应用方案失败（可能处于锁定状态）" }
                "已应用配置方案"
            }
        }
        else -> error("未知动作")
    }

    private fun applyContentAction(context: Context, repo: MinusOneRepository, args: JsonObject): String {
        val text = str(args, "text")
        return when (str(args, "operation")) {
            "add_todo" -> {
                check(repo.addTodo(text)) { "添加待办失败（内容为空或保存被拒绝）" }
                "已添加待办：$text"
            }
            "toggle_todo" -> {
                check(repo.toggleTodo(str(args, "todoId"))) { "切换待办状态失败（保存被拒绝）" }
                "已切换待办状态"
            }
            "delete_todo" -> SelfAgentLayoutExtraExecutors.execDeleteTodo(repo, args)
            "set_note" -> {
                check(repo.updateNoteText(text)) { "更新便签失败（保存被拒绝）" }
                "已更新便签正文"
            }
            "append_note" -> {
                check(repo.appendNoteText(text)) { "追加便签失败（保存被拒绝）" }
                "已追加便签内容"
            }
            "clear_unpinned" -> {
                check(repo.tryClearUnpinnedClipboard() == ClipboardClearResult.ACCEPTED) {
                    "清空未置顶剪贴板失败（保存被拒绝）"
                }
                if (!clearUnpinnedStashSynchronously(context)) {
                    throw PartialBatchMutationException("已清空未置顶剪贴板，但清空未置顶中转站失败（落盘未完成）")
                }
                "已清空未置顶剪贴板与中转站"
            }
            else -> error("无效内容操作")
        }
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
            val currentPageId = repo.state.value.pages.getOrNull(repo.state.value.currentPageIndex)?.id.orEmpty()
            val item = buildUpsertedScenarioItem(
                existing = current.getOrNull(idx),
                pkg = pkg,
                cond = cond,
                currentPageId = currentPageId,
                args = args
            )
            if (idx >= 0) current[idx] = item else current += item
        }
    }

    private fun applyCustomCardInstall(context: Context, repo: MinusOneRepository, action: PendingAgentAction): String =
        applyCustomCardInstallForDir(context.filesDir, repo, action)

    internal fun applyCustomCardInstallForDir(filesDir: java.io.File, repo: MinusOneRepository, action: PendingAgentAction): String {
        val pkg = action.stagedCustomCard ?: error("缺少已校验卡片包")
        val locked = repo.state.value.advancedConfig.layoutLocked
        val pageIdx = if (locked) -1 else resolveTargetCardPageIndex(repo, action.targetPageId)
        val store = CustomCardPackageStore.forAppFilesDir(filesDir)
        val existedBefore = store.listInstalled().any { it.manifest.id == pkg.manifest.id }
        val installed = store.commitImport(pkg).getOrThrow()
        if (locked) {
            return "已安装自定义卡片「${installed.manifest.name}」至本地卡片库（当前布局已锁定，未自动放入页面）"
        }
        val item = ComponentItem(
            type = ComponentType.CUSTOM_CARD,
            title = installed.manifest.name,
            customCardId = installed.manifest.id,
            w = installed.manifest.defaultW,
            h = installed.manifest.defaultH
        )
        val beforeCount = repo.state.value.pages.getOrNull(pageIdx)?.components?.size ?: 0
        repo.addComponentToPage(pageIdx, item)
        val afterCount = repo.state.value.pages.getOrNull(pageIdx)?.components?.size ?: 0
        if (afterCount <= beforeCount) {
            if (!existedBefore) runCatching { store.deleteCard(installed.manifest.id) }
            error("自定义卡片写入页面失败（可能已被锁定）")
        }
        return "已安装自定义卡片「${installed.manifest.name}」并添加到第 ${pageIdx + 1} 页"
    }

    private fun resolveTargetCardPageIndex(repo: MinusOneRepository, pageId: String?): Int {
        val targetIdx = if (pageId != null) repo.state.value.pages.indexOfFirst { it.id == pageId }.takeIf { it >= 0 } else null
        val pageIdx = targetIdx ?: repo.state.value.currentPageIndex
        check(pageIdx in repo.state.value.pages.indices) { "目标页面不存在，无法放置自定义卡片" }
        return pageIdx
    }

    private suspend fun applyFeatureAction(
        context: Context,
        repo: MinusOneRepository,
        args: JsonObject,
        onOpenPanelPod: (String) -> Boolean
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
        "open_stash_pod" -> SelfAgentLayoutExtraExecutors.execPanelPodTarget(POD_TARGET_STASH, "打开中转站浮舱", onOpenPanelPod)
        "open_monitor_pod" -> SelfAgentLayoutExtraExecutors.execPanelPodTarget(POD_TARGET_MONITOR, "打开实时监控浮舱", onOpenPanelPod)
        "open_browser" -> SelfAgentLayoutExtraExecutors.execPanelPodTarget(
            SelfAgentLayoutExtraExecutors.resolveBrowserPodTarget(args),
            "打开内置浏览器",
            onOpenPanelPod
        )
        "open_file_browser" ->
            SelfAgentLayoutExtraExecutors.execPanelPodTarget(POD_TARGET_FILE_BROWSER, "打开文件浏览器", onOpenPanelPod)
        "open_settings" -> execOpenSettingsAction(context, args)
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
        "webdav_upload" -> SelfAgentLayoutExtraExecutors.execWebDavUpload(context, repo, args)
        else -> error("未知功能")
    }

    private fun applyDeleteAction(context: Context, repo: MinusOneRepository, args: JsonObject): String = when (str(args, "target")) {
        "page" -> {
            val idx = SelfAgentUndoAndApprovalSupport.resolveBoundPageIndex(repo, args)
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

private data class BatchExecutionState(
    val existingIdsBefore: Set<String>,
    val installedCardsToRemove: LinkedHashSet<String> = linkedSetOf(),
    val logs: MutableList<String> = mutableListOf(),
    var okCount: Int = 0,
    var localMutatedCount: Int = 0
)

private suspend fun runConfirmedBatchStep(
    state: BatchExecutionState,
    action: PendingAgentAction,
    args: JsonObject,
    runner: suspend () -> String
) {
    val res = runCatching { runner() }
    res.exceptionOrNull()?.let { if (it is CancellationException) throw it }
    if (res.isSuccess) {
        state.okCount++
        if (isLocalMutableAgentAction(action, args)) state.localMutatedCount++
        state.logs += res.getOrThrow()
        if (action.toolName == AgentToolRegistry.TOOL_BUILD_CUSTOM_CARD) {
            val cardId = action.stagedCustomCard?.manifest?.id
            if (!cardId.isNullOrBlank() && cardId !in state.existingIdsBefore) {
                state.installedCardsToRemove += cardId
            }
        }
    } else {
        val err = res.exceptionOrNull()
        if (err is PartialBatchMutationException && isLocalMutableAgentAction(action, args)) state.localMutatedCount++
        state.logs += "失败(${action.title}): ${err?.message ?: "未知错误"}"
    }
}

private data class StashUndoCapture(
    val encodedItemsJson: String?,
    val backupFilePaths: Map<String, String>,
    val skippedBinaryCount: Int
)

private data class StashBackupProgress(
    val undoDir: File,
    val cacheRoot: File,
    val backupMap: LinkedHashMap<String, String> = linkedMapOf(),
    var totalBytes: Long = 0L,
    var skippedBinary: Int = 0
)

private fun captureStashSnapshotIfNeeded(
    context: Context,
    operationId: String,
    actions: List<PendingAgentAction>,
    parsedArgs: List<JsonObject>
): StashUndoCapture {
    val touchesStash = actions.indices.any { idx ->
        actions[idx].toolName == AgentToolRegistry.TOOL_MANAGE_CONTENT &&
            parsedArgs[idx]["operation"]?.jsonPrimitive?.contentOrNull?.trim() == "clear_unpinned"
    }
    if (!touchesStash) return StashUndoCapture(null, emptyMap(), 0)
    return runCatching {
        TransferStashStore.ensureLoaded(context)
        val cacheRoot = TransferStashStore.stashCacheDir(context).canonicalFile
        val undoDir = SelfAgentUndoAndApprovalSupport.undoStashDirForOperation(context, operationId).apply {
            deleteRecursively()
            mkdirs()
        }
        val state = StashBackupProgress(undoDir, cacheRoot)
        val restorable = TransferStashStore.items.value.filter { item ->
            item.kind == TransferStashKind.TEXT || tryBackupStashBinary(item.localCachePath, state)
        }
        StashUndoCapture(TransferStashOperations.encode(restorable), state.backupMap, state.skippedBinary)
    }.getOrDefault(StashUndoCapture(null, emptyMap(), 0))
}

private fun tryBackupStashBinary(localCachePath: String, state: StashBackupProgress): Boolean {
    if (localCachePath.isBlank()) return false
    val file = runCatching { File(localCachePath).canonicalFile }.getOrNull() ?: return false
    if (file.parentFile != state.cacheRoot || !file.isFile) return false
    val len = file.length().coerceAtLeast(0L)
    if (len > MAX_UNDO_SINGLE_FILE_BYTES || state.totalBytes + len > MAX_UNDO_STASH_BYTES) {
        state.skippedBinary++
        return false
    }
    val backupFile = File(state.undoDir, UUID.randomUUID().toString())
    val copied = runCatching {
        file.inputStream().use { input -> backupFile.outputStream().use { out -> input.copyTo(out) } }
        true
    }.getOrDefault(false)
    if (!copied) {
        state.skippedBinary++
        return false
    }
    state.totalBytes += len
    state.backupMap[file.absolutePath] = backupFile.absolutePath
    return true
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

private fun sha256Hex(raw: String): String =
    MessageDigest.getInstance("SHA-256").digest(raw.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(Locale.ROOT, it) }
