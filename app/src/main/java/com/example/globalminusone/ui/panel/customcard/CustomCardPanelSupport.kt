package com.example.globalminusone.ui.panel.customcard

import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.globalminusone.data.ComponentItem
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.customcard.CustomCardPackageStore
import com.example.globalminusone.data.customcard.CustomCardPermission
import com.example.globalminusone.data.customcard.CustomCardRuntime
import com.example.globalminusone.data.customcard.DeclarativeAction
import com.example.globalminusone.data.customcard.DeclarativeCardSpec
import com.example.globalminusone.data.customcard.DeclarativeEvalContext
import com.example.globalminusone.data.customcard.DeclarativeNode
import com.example.globalminusone.data.customcard.DeclarativeTemplateEvaluator
import com.example.globalminusone.data.customcard.LoadedCustomCard
import com.example.globalminusone.system.ai.ScreenCaptureAiBridge
import com.example.globalminusone.system.customcard.CustomCardHostGateway
import com.example.globalminusone.system.customcard.DeclarativeHostCallbacks
import com.example.globalminusone.ui.AppIcons as Icons
import com.example.globalminusone.ui.panel.cards.CardColorPalette
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

internal data class CustomCardRuntimeViewState(
    val storageValues: Map<String, String> = emptyMap(),
    val hostMetrics: Map<String, String> = emptyMap(),
    val hostLists: Map<String, JsonArray> = emptyMap(),
    val remoteData: JsonElement? = null,
    val runtimeError: String? = null
)

@Stable
internal class CustomCardSlotState(initialStorage: Map<String, String>) {
    var viewState by mutableStateOf(CustomCardRuntimeViewState(storageValues = initialStorage))
    val actionMutex = Mutex()
    var initialDataReady by mutableStateOf(false)
    var mountedExecuted: Boolean = false
    var lastPanelActive: Boolean = false
}

internal fun buildSlotEvalContext(
    card: LoadedCustomCard,
    propsJson: String,
    viewState: CustomCardRuntimeViewState
): DeclarativeEvalContext {
    val hasStoragePerm = CustomCardPermission.STORAGE in card.record.effectivePermissions()
    val safeStorage = if (hasStoragePerm) viewState.storageValues else emptyMap()
    val props = DeclarativeTemplateEvaluator.mergeProps(card.record.manifest, propsJson)
    return DeclarativeEvalContext(
        props = props,
        storage = safeStorage,
        host = viewState.hostMetrics,
        data = viewState.remoteData,
        hostLists = viewState.hostLists
    )
}

internal fun openCustomCardPanelPage(repository: MinusOneRepository?, target: String): Boolean {
    val repo = repository ?: return false
    val pages = repo.state.value.pages
    val idx = target.toIntOrNull()?.let { raw -> if (raw in 1..pages.size) raw - 1 else raw }
        ?: pages.indexOfFirst { it.id == target || it.name == target }
    if (idx !in pages.indices) return false
    repo.setCurrentPageIndex(idx)
    return true
}

internal object CustomCardPanelMemoryCache {
    private val cache = ConcurrentHashMap<String, Triple<Long, LoadedCustomCard?, Map<String, String>>>()

    fun getIfCurrent(cardId: String, revision: Long): Pair<LoadedCustomCard?, Map<String, String>>? {
        val entry = cache[cardId] ?: return null
        return if (entry.first == revision) entry.second to entry.third else null
    }

    fun put(cardId: String, revision: Long, loaded: LoadedCustomCard?, storage: Map<String, String>) {
        if (cache.size > 64) cache.clear()
        cache[cardId] = Triple(revision, loaded, storage)
    }
}

internal fun buildDeclarativeHostCallbacks(repository: MinusOneRepository?): DeclarativeHostCallbacks =
    object : DeclarativeHostCallbacks {
        override fun readNoteText(): String = repository?.state?.value?.noteText.orEmpty()
        override fun writeNoteText(text: String): Boolean =
            repository?.let { it.updateNoteText(text); true } == true
        override fun readTodos(): JsonArray = buildJsonArray {
            repository?.state?.value?.todos.orEmpty().forEach { todo ->
                add(buildJsonObject {
                    put("id", todo.id)
                    put("content", todo.content)
                    put("done", todo.done)
                    put("createdAt", todo.createdAt)
                })
            }
        }
        override fun addTodo(content: String): Boolean = repository?.let { it.addTodo(content); true } == true
        override fun toggleTodo(id: String): Boolean {
            val repo = repository ?: return false
            if (repo.state.value.todos.none { it.id == id }) return false
            repo.toggleTodo(id)
            return true
        }
        override fun deleteTodo(id: String): Boolean {
            val repo = repository ?: return false
            if (repo.state.value.todos.none { it.id == id }) return false
            repo.deleteTodo(id)
            return true
        }
        override fun openPanelPage(target: String): Boolean = openCustomCardPanelPage(repository, target)
        override fun openAiWindow(prompt: String): Boolean {
            ScreenCaptureAiBridge.openPanelAiWindow(diagnostics = false, prefillPrompt = prompt)
            return true
        }
        override fun readClipboardHistory(limit: Int): JsonArray = buildJsonArray {
            repository?.state?.value?.clipboardHistory.orEmpty().take(limit.coerceIn(1, 50)).forEach { rec ->
                add(buildJsonObject {
                    put("id", rec.id)
                    put("text", rec.text)
                    put("pinned", rec.pinned)
                    put("timestamp", rec.timestamp)
                })
            }
        }
    }

@Suppress("LongParameterList")
internal suspend fun handleDeclarativeCardActionChain(
    context: Context,
    store: CustomCardPackageStore,
    repository: MinusOneRepository?,
    card: LoadedCustomCard,
    actions: List<DeclarativeAction>,
    evalCtx: DeclarativeEvalContext,
    cardId: String,
    storeRevision: Long,
    slotState: CustomCardSlotState,
    onRequestRefresh: () -> Unit,
    onRequestExpandPod: () -> Unit,
    onRequestHaptic: () -> Unit
) {
    if (actions.isEmpty()) return
    slotState.actionMutex.withLock {
        val latestCtx = evalCtx.copy(storage = slotState.viewState.storageValues)
        CustomCardHostGateway.executeActionChain(
            context = context,
            store = store,
            manifest = card.record.effectiveManifest(),
            actions = actions,
            evalCtx = latestCtx,
            hostCallbacks = buildDeclarativeHostCallbacks(repository)
        )
            .onSuccess { out ->
                val isStash = actions.any { it.type.trim().equals("stash", ignoreCase = true) }
                if (isStash && out.message.isNotEmpty()) {
                    Toast.makeText(context, "已存入临时中转站", Toast.LENGTH_SHORT).show()
                } else if (out.message.isNotBlank()) {
                    Toast.makeText(context, out.message, Toast.LENGTH_SHORT).show()
                }
                out.updatedStorage?.let { updated ->
                    slotState.viewState = slotState.viewState.copy(storageValues = updated)
                    CustomCardPanelMemoryCache.put(cardId, storeRevision, card, updated)
                }
                if (out.requestHaptic) onRequestHaptic()
                if (out.requestRefresh) onRequestRefresh()
                if (out.requestExpandPod) onRequestExpandPod()
            }
            .onFailure {
                if (it is CancellationException) throw it
                Toast.makeText(context, it.message ?: "动作执行失败", Toast.LENGTH_SHORT).show()
            }
    }
}

@Suppress("LongParameterList")
internal suspend fun handleDeclarativeCardAction(
    context: Context,
    store: CustomCardPackageStore,
    repository: MinusOneRepository?,
    card: LoadedCustomCard,
    action: DeclarativeAction,
    evalCtx: DeclarativeEvalContext,
    cardId: String,
    storeRevision: Long,
    slotState: CustomCardSlotState,
    onRequestRefresh: () -> Unit,
    onRequestExpandPod: () -> Unit
) {
    handleDeclarativeCardActionChain(
        context, store, repository, card, listOf(action), evalCtx, cardId,
        storeRevision, slotState, onRequestRefresh, onRequestExpandPod, onRequestHaptic = {}
    )
}

@Composable
internal fun CustomCardCompactHeader(
    title: String,
    showExpand: Boolean,
    colors: CardColorPalette,
    onReload: () -> Unit,
    onExpandPod: () -> Unit
) {
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = title,
            color = colors.titleColor,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        IconButton(onClick = onReload, modifier = Modifier.size(22.dp)) {
            Icon(
                Icons.Rounded.Refresh,
                contentDescription = "刷新",
                tint = colors.textSecondary,
                modifier = Modifier.size(13.dp)
            )
        }
        if (showExpand) {
            IconButton(onClick = onExpandPod, modifier = Modifier.size(22.dp)) {
                Icon(
                    Icons.Rounded.OpenInNew,
                    contentDescription = "展开",
                    tint = colors.textSecondary,
                    modifier = Modifier.size(13.dp)
                )
            }
        }
    }
}

@Composable
internal fun CustomCardFallbackBox(
    title: String,
    message: String,
    colors: CardColorPalette,
    onReload: () -> Unit
) {
    Box(modifier = Modifier.fillMaxSize().padding(10.dp), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, color = colors.textPrimary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
            Text(message, color = colors.textSecondary, fontSize = 10.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Spacer(modifier = Modifier.height(2.dp))
            TextButton(onClick = onReload) { Text("重试", color = colors.accent, fontSize = 11.sp) }
        }
    }
}

internal fun resolveFallbackMessage(item: ComponentItem, loaded: LoadedCustomCard?): String? = when {
    loaded == null && item.customCardId.isBlank() -> "请在属性编辑中选择已导入卡片"
    loaded == null -> "卡片未找到或已卸载：${item.customCardId}"
    !loaded.record.meta.enabled -> "该自定义卡片已在设置中停用"
    loaded.record.manifest.runtime == CustomCardRuntime.WEBVIEW ->
        if (loaded.cardDir == null) "网页卡片目录缺失" else null
    loaded.spec == null -> "声明式卡片内容解析失败"
    else -> null
}

internal fun resolveRefreshIntervalSec(manifestMinSec: Int, specRefreshSec: Int): Int =
    if (specRefreshSec <= 0) 0 else maxOf(manifestMinSec, specRefreshSec).coerceAtLeast(3)

internal fun specHasExpandableUi(spec: DeclarativeCardSpec?): Boolean {
    if (spec == null) return false
    if (spec.expandedBody.isNotEmpty()) return true
    return spec.body.any { nodeHasExpandAction(it) }
}

private fun nodeHasExpandAction(node: DeclarativeNode): Boolean {
    if (node.action?.type.equals("expand_pod", ignoreCase = true)) return true
    if (node.itemTemplate?.let { nodeHasExpandAction(it) } == true) return true
    return node.children.any { nodeHasExpandAction(it) }
}
