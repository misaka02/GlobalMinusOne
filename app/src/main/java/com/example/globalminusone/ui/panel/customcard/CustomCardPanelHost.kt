package com.example.globalminusone.ui.panel.customcard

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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.globalminusone.data.ComponentItem
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.customcard.CustomCardPackageStore
import com.example.globalminusone.data.customcard.CustomCardPermission
import com.example.globalminusone.data.customcard.CustomCardRuntime
import com.example.globalminusone.data.customcard.CustomCardStoreRegistry
import com.example.globalminusone.data.customcard.DeclarativeAction
import com.example.globalminusone.data.customcard.DeclarativeCardSpec
import com.example.globalminusone.data.customcard.DeclarativeEvalContext
import com.example.globalminusone.data.customcard.DeclarativeNode
import com.example.globalminusone.data.customcard.DeclarativeTemplateEvaluator
import com.example.globalminusone.data.customcard.LoadedCustomCard
import com.example.globalminusone.data.policy.FloatingPodHorizontalAnchor
import com.example.globalminusone.system.customcard.CustomCardHostGateway
import com.example.globalminusone.ui.AppIcons as Icons
import com.example.globalminusone.ui.panel.cards.CardColorPalette
import com.example.globalminusone.ui.panel.cards.LocalCardColors
import com.example.globalminusone.ui.panel.keyboard.FloatingPodKind
import com.example.globalminusone.ui.panel.keyboard.FunctionalCardPopOutWrapper
import com.example.globalminusone.ui.panel.keyboard.LocalKeyboardCandidateOverlayHost
import com.example.globalminusone.ui.panel.layout.LocalPageViewportActive
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap
import kotlinx.serialization.json.JsonElement

private data class CustomCardRuntimeViewState(
    val storageValues: Map<String, String> = emptyMap(),
    val hostMetrics: Map<String, String> = emptyMap(),
    val remoteData: JsonElement? = null,
    val runtimeError: String? = null
)

@Stable
private class CustomCardSlotState(initialStorage: Map<String, String>) {
    var viewState by mutableStateOf(CustomCardRuntimeViewState(storageValues = initialStorage))
    val actionMutex = Mutex()
}

private object CustomCardPanelMemoryCache {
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

@Composable
internal fun CustomCardPanelSlot(
    item: ComponentItem,
    isEditMode: Boolean,
    repository: MinusOneRepository
) {
    val context = LocalContext.current
    val actionScope = rememberCoroutineScope()
    val overlayHost = LocalKeyboardCandidateOverlayHost.current
    val store = remember(context) { CustomCardPackageStore.forAppFilesDir(context.filesDir) }
    val storeRevision by CustomCardStoreRegistry.revision.collectAsState()
    val panelExpanded by repository.isPanelExpanded.collectAsState()
    val loadedState = rememberAsyncLoadedCustomCard(item.customCardId, storeRevision, store)
    val loaded = loadedState.first
    val slotState = remember(item.customCardId, storeRevision) { CustomCardSlotState(loadedState.second) }
    LaunchedEffect(loadedState.second) {
        if (slotState.viewState.storageValues.isEmpty() && loadedState.second.isNotEmpty()) {
            slotState.viewState = slotState.viewState.copy(storageValues = loadedState.second)
        }
    }
    var refreshTrigger by remember { mutableIntStateOf(0) }
    val isWebReady = loaded?.record?.manifest?.runtime == CustomCardRuntime.WEBVIEW && loaded.record.meta.enabled
    val panelActive = panelExpanded && LocalPageViewportActive.current

    BindCustomCardDataEffect(
        active = panelActive && loaded?.record?.manifest?.runtime != CustomCardRuntime.WEBVIEW,
        loaded = loaded, propsJson = item.customCardPropsJson, refreshTrigger = refreshTrigger,
        store = store, repository = repository, slotState = slotState
    )

    CustomCardPopOutFrame(
        args = CustomCardHostArgs(
            item = item, loaded = loaded, isWebReady = isWebReady, panelActive = panelActive,
            isEditMode = isEditMode, store = store, repository = repository, slotState = slotState,
            onRefresh = { refreshTrigger++ }, onExpandPod = { overlayHost?.requestAutoOpenPod(item.id) },
            onAction = { action, evalCtx ->
                val card = loaded ?: return@CustomCardHostArgs
                actionScope.launch {
                    handleDeclarativeCardAction(
                        context = context, store = store, card = card, action = action, evalCtx = evalCtx,
                        cardId = item.customCardId, storeRevision = storeRevision, slotState = slotState,
                        onRequestRefresh = { refreshTrigger++ },
                        onRequestExpandPod = { overlayHost?.requestAutoOpenPod(item.id) }
                    )
                }
            }
        )
    )
}

@Composable
private fun rememberAsyncLoadedCustomCard(
    cardId: String,
    storeRevision: Long,
    store: CustomCardPackageStore
): Pair<LoadedCustomCard?, Map<String, String>> {
    val cachedEntry = remember(cardId, storeRevision) {
        if (cardId.isBlank()) null to emptyMap() else CustomCardPanelMemoryCache.getIfCurrent(cardId, storeRevision)
    }
    val state by produceState(
        initialValue = cachedEntry ?: (null to emptyMap()),
        key1 = cardId,
        key2 = storeRevision
    ) {
        if (cardId.isBlank()) {
            value = null to emptyMap()
        } else if (cachedEntry == null) {
            val fresh = withContext(Dispatchers.IO) {
                val card = store.loadCard(cardId)
                val hasStorage = card?.record?.manifest?.parsedPermissions()
                    ?.contains(CustomCardPermission.STORAGE) == true
                card to (if (hasStorage) store.readStorage(cardId) else emptyMap())
            }
            CustomCardPanelMemoryCache.put(cardId, storeRevision, fresh.first, fresh.second)
            value = fresh
        }
    }
    return state
}

@Suppress("LongParameterList")
private suspend fun handleDeclarativeCardAction(
    context: android.content.Context,
    store: CustomCardPackageStore,
    card: LoadedCustomCard,
    action: DeclarativeAction,
    evalCtx: DeclarativeEvalContext,
    cardId: String,
    storeRevision: Long,
    slotState: CustomCardSlotState,
    onRequestRefresh: () -> Unit,
    onRequestExpandPod: () -> Unit
) {
    slotState.actionMutex.withLock {
        val latestCtx = evalCtx.copy(storage = slotState.viewState.storageValues)
        CustomCardHostGateway.executeActionAsync(context, store, card.record.manifest, action, latestCtx)
            .onSuccess { out ->
                if (action.type.trim().equals("stash", ignoreCase = true) && out.message.isNotEmpty()) {
                    Toast.makeText(context, "已存入临时中转站", Toast.LENGTH_SHORT).show()
                }
                out.updatedStorage?.let { updated ->
                    slotState.viewState = slotState.viewState.copy(storageValues = updated)
                    CustomCardPanelMemoryCache.put(cardId, storeRevision, card, updated)
                }
                if (out.requestRefresh) onRequestRefresh()
                if (out.requestExpandPod) onRequestExpandPod()
            }
            .onFailure {
                if (it is CancellationException) throw it
                Toast.makeText(context, it.message ?: "动作执行失败", Toast.LENGTH_SHORT).show()
            }
    }
}

private data class CustomCardHostArgs(
    val item: ComponentItem,
    val loaded: LoadedCustomCard?,
    val isWebReady: Boolean,
    val panelActive: Boolean,
    val isEditMode: Boolean,
    val store: CustomCardPackageStore,
    val repository: MinusOneRepository,
    val slotState: CustomCardSlotState,
    val onRefresh: () -> Unit,
    val onExpandPod: () -> Unit,
    val onAction: (DeclarativeAction, DeclarativeEvalContext) -> Unit
)

@Composable
private fun CustomCardPopOutFrame(
    args: CustomCardHostArgs,
    modifier: Modifier = Modifier
) {
    val overlayHost = LocalKeyboardCandidateOverlayHost.current
    val item = args.item
    val loaded = args.loaded
    val isWebReady = args.isWebReady
    val podOpenForThis = overlayHost?.activeFunctionalPod?.ownerCardId == item.id
    var webReloadNonce by remember { mutableIntStateOf(0) }
    FunctionalCardPopOutWrapper(
        item = item, podKind = FloatingPodKind.CUSTOM_CARD,
        defaultTitle = loaded?.record?.manifest?.name ?: item.title.ifBlank { "自定义卡片" },
        icon = Icons.Rounded.Code, isEditMode = args.isEditMode,
        horizontalAnchor = FloatingPodHorizontalAnchor.DOCK_ACTIVE_SIDE,
        podWidthDp = if (isWebReady) 328f else 312f,
        podHeightDp = if (isWebReady) 380f else 320f,
        showHeader = true,
        inlineTapOpensPod = !isWebReady && specHasExpandableUi(loaded?.spec),
        inlineContent = {
            if (isWebReady && loaded != null) {
                WebCustomCardInlineContainer(
                    item = item, loaded = loaded, slotMounted = args.panelActive,
                    webActive = args.panelActive && !podOpenForThis, store = args.store,
                    repository = args.repository, isEditMode = args.isEditMode,
                    reloadNonce = webReloadNonce, onReload = { webReloadNonce++ },
                    onExpandPod = args.onExpandPod, modifier = modifier
                )
            } else {
                CustomCardSlotBody(
                    item, loaded, args.slotState.viewState, args.isEditMode, false,
                    args.onRefresh, args.onExpandPod, args.onAction
                )
            }
        },
        podContent = { _ ->
            if (isWebReady && loaded != null) {
                WebCustomCardSurface(
                    item = item, loaded = loaded, slotMounted = true, webActive = true,
                    store = args.store, repository = args.repository, isEditMode = false,
                    isPodView = true, reloadTrigger = webReloadNonce
                )
            } else {
                CustomCardSlotBody(
                    item, loaded, args.slotState.viewState, false, true,
                    args.onRefresh, {}, args.onAction
                )
            }
        }
    )
}

@Composable
private fun WebCustomCardInlineContainer(
    item: ComponentItem,
    loaded: LoadedCustomCard,
    slotMounted: Boolean,
    webActive: Boolean,
    store: CustomCardPackageStore,
    repository: MinusOneRepository,
    isEditMode: Boolean = false,
    reloadNonce: Int = 0,
    onReload: () -> Unit = {},
    onExpandPod: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val colors = LocalCardColors.current
    Column(modifier = modifier.fillMaxSize().padding(horizontal = 8.dp, vertical = 6.dp)) {
        CustomCardCompactHeader(
            title = item.title.ifBlank { loaded.record.manifest.name },
            showExpand = true,
            colors = colors,
            onReload = onReload,
            onExpandPod = onExpandPod
        )
        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            WebCustomCardSurface(
                item = item,
                loaded = loaded,
                slotMounted = slotMounted,
                webActive = webActive,
                store = store,
                repository = repository,
                isEditMode = isEditMode,
                isPodView = false,
                reloadTrigger = reloadNonce,
                onExpandPod = onExpandPod
            )
        }
    }
}

@Composable
private fun BindCustomCardDataEffect(
    active: Boolean,
    loaded: LoadedCustomCard?,
    propsJson: String,
    refreshTrigger: Int,
    store: CustomCardPackageStore,
    repository: MinusOneRepository,
    slotState: CustomCardSlotState
) {
    val context = LocalContext.current
    LaunchedEffect(active, loaded, propsJson, refreshTrigger) {
        if (!active || loaded == null || !loaded.record.meta.enabled) return@LaunchedEffect
        val manifest = loaded.record.manifest
        val spec = loaded.spec ?: return@LaunchedEffect
        val props = DeclarativeTemplateEvaluator.mergeProps(manifest, propsJson)
        val intervalSec = resolveRefreshIntervalSec(manifest.minRefreshSec, spec.refreshSec)
        while (isActive) {
            val metrics = withContext(Dispatchers.IO) {
                CustomCardHostGateway.readHostMetrics(context, manifest) {
                    repository.currentForegroundPackage.value
                }
            }
            slotState.viewState = slotState.viewState.copy(hostMetrics = metrics)
            spec.dataSource?.let { source ->
                refreshRemoteDataIfNeeded(source, loaded.record.manifest, props, metrics, slotState, store)
            }
            if (intervalSec <= 0) break
            delay(intervalSec * 1_000L)
        }
    }
}

private suspend fun refreshRemoteDataIfNeeded(
    source: com.example.globalminusone.data.customcard.DeclarativeHttpSource,
    manifest: com.example.globalminusone.data.customcard.CustomCardManifest,
    props: Map<String, String>,
    metrics: Map<String, String>,
    slotState: CustomCardSlotState,
    store: CustomCardPackageStore
) {
    val hasStoragePerm = CustomCardPermission.STORAGE in manifest.parsedPermissions()
    val snapshot = slotState.viewState
    val storageMap = if (hasStoragePerm) snapshot.storageValues else emptyMap()
    val ctx = DeclarativeEvalContext(props, storageMap, metrics, snapshot.remoteData)
    val resolvedUrl = DeclarativeTemplateEvaluator.renderText(source.url, ctx)
    CustomCardHostGateway.fetchHttpsJson(source, manifest, resolvedUrl)
        .onSuccess { element ->
            slotState.viewState = slotState.viewState.copy(remoteData = element, runtimeError = null)
        }
        .onFailure { err ->
            if (err is CancellationException) throw err
            val msg = err.message ?: "请求数据失败"
            slotState.viewState = slotState.viewState.copy(runtimeError = msg)
            withContext(Dispatchers.IO) { store.recordError(manifest.id, msg) }
        }
}

@Composable
private fun CustomCardSlotBody(
    item: ComponentItem,
    loaded: LoadedCustomCard?,
    viewState: CustomCardRuntimeViewState,
    isEditMode: Boolean,
    isPodView: Boolean,
    onReload: () -> Unit,
    onExpandPod: () -> Unit,
    onAction: (DeclarativeAction, DeclarativeEvalContext) -> Unit
) {
    val colors = LocalCardColors.current
    val fallbackMsg = resolveFallbackMessage(item, loaded)
    if (fallbackMsg != null) {
        val fallbackTitle = loaded?.record?.manifest?.name ?: item.title.ifBlank { "未绑定自定义卡片" }
        CustomCardFallbackBox(fallbackTitle, fallbackMsg, colors, onReload)
        return
    }
    val card = loaded ?: return
    val spec = card.spec ?: return
    val hasStoragePerm = CustomCardPermission.STORAGE in card.record.manifest.parsedPermissions()
    val safeStorage = if (hasStoragePerm) viewState.storageValues else emptyMap()
    val props = DeclarativeTemplateEvaluator.mergeProps(card.record.manifest, item.customCardPropsJson)
    val evalCtx = DeclarativeEvalContext(props, safeStorage, viewState.hostMetrics, viewState.remoteData)
    val nodes = if (isPodView && spec.expandedBody.isNotEmpty()) spec.body + spec.expandedBody else spec.body

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        if (!isPodView) {
            CustomCardCompactHeader(
                title = item.title.ifBlank { card.record.manifest.name },
                showExpand = spec.expandedBody.isNotEmpty(),
                colors = colors,
                onReload = onReload,
                onExpandPod = onExpandPod
            )
        }
        viewState.runtimeError?.takeIf { it.isNotBlank() }?.let { err ->
            Text("异常：$err", color = Color(0xFFDC2626), fontSize = 10.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        DeclarativeNodeList(nodes = nodes, ctx = evalCtx, colors = colors, isEditMode = isEditMode, onAction = onAction)
    }
}

@Composable
private fun CustomCardCompactHeader(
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
            Icon(Icons.Rounded.Refresh, contentDescription = "刷新", tint = colors.textSecondary, modifier = Modifier.size(13.dp))
        }
        if (showExpand) {
            IconButton(onClick = onExpandPod, modifier = Modifier.size(22.dp)) {
                Icon(Icons.Rounded.OpenInNew, contentDescription = "展开", tint = colors.textSecondary, modifier = Modifier.size(13.dp))
            }
        }
    }
}

@Composable
private fun CustomCardFallbackBox(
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

private fun resolveFallbackMessage(item: ComponentItem, loaded: LoadedCustomCard?): String? = when {
    loaded == null && item.customCardId.isBlank() -> "请在属性编辑中选择已导入卡片"
    loaded == null -> "卡片未找到或已卸载：${item.customCardId}"
    !loaded.record.meta.enabled -> "该自定义卡片已在设置中停用"
    loaded.record.manifest.runtime == CustomCardRuntime.WEBVIEW ->
        if (loaded.cardDir == null) "网页卡片目录缺失" else null
    loaded.spec == null -> "声明式卡片内容解析失败"
    else -> null
}

private fun resolveRefreshIntervalSec(manifestMinSec: Int, specRefreshSec: Int): Int =
    if (specRefreshSec <= 0) 0 else maxOf(manifestMinSec, specRefreshSec).coerceAtLeast(3)

private fun specHasExpandableUi(spec: DeclarativeCardSpec?): Boolean {
    if (spec == null) return false
    if (spec.expandedBody.isNotEmpty()) return true
    return spec.body.any { nodeHasExpandAction(it) }
}

private fun nodeHasExpandAction(node: DeclarativeNode): Boolean {
    if (node.action?.type.equals("expand_pod", ignoreCase = true)) return true
    if (node.itemTemplate?.let { nodeHasExpandAction(it) } == true) return true
    return node.children.any { nodeHasExpandAction(it) }
}
