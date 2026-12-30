package com.example.globalminusone.ui.panel.customcard

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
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
import com.example.globalminusone.data.customcard.DeclarativeEvalContext
import com.example.globalminusone.data.customcard.DeclarativeTemplateEvaluator
import com.example.globalminusone.data.customcard.LoadedCustomCard
import com.example.globalminusone.data.policy.FloatingPodHorizontalAnchor
import com.example.globalminusone.system.customcard.CustomCardHostGateway
import com.example.globalminusone.system.customcard.CustomCardImageLoader
import com.example.globalminusone.system.customcard.DeclarativeHostActionExecutor
import com.example.globalminusone.ui.AppIcons as Icons
import com.example.globalminusone.ui.panel.LocalPanelActions
import com.example.globalminusone.ui.panel.cards.LocalCardColors
import com.example.globalminusone.ui.panel.gesture.PanelGestureAxis
import com.example.globalminusone.ui.panel.gesture.ownPanelScrollGestures
import com.example.globalminusone.ui.panel.gesture.rememberPanelFlingBehavior
import com.example.globalminusone.ui.panel.keyboard.FloatingPodKind
import com.example.globalminusone.ui.panel.keyboard.FunctionalCardPopOutWrapper
import com.example.globalminusone.ui.panel.keyboard.LocalKeyboardCandidateOverlayHost
import com.example.globalminusone.ui.panel.LocalPageViewportActive
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun CustomCardPanelSlot(
    item: ComponentItem,
    isEditMode: Boolean,
    repository: MinusOneRepository
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val actionScope = rememberCoroutineScope()
    val overlayHost = LocalKeyboardCandidateOverlayHost.current
    val closePanelForExternal = LocalPanelActions.current.closePanelForExternalApp
    val latestClosePanel by rememberUpdatedState(closePanelForExternal)
    val store = remember(context) { CustomCardPackageStore.forAppFilesDir(context.filesDir) }
    val cardRevisions by CustomCardStoreRegistry.cardRevisions.collectAsState()
    val storageRevisions by CustomCardStoreRegistry.storageRevisions.collectAsState()
    val cardRevision = cardRevisions[item.customCardId] ?: 0L
    val storageRevision = storageRevisions[item.customCardId] ?: 0L
    val panelExpanded by repository.isPanelExpanded.collectAsState()
    val loadedState = rememberAsyncLoadedCustomCard(item.customCardId, cardRevision, store)
    val loaded = loadedState.first
    val slotState = remember(item.id, item.customCardId, cardRevision) { CustomCardSlotState(loadedState.second) }
    BindCustomCardStorageSyncEffect(item.customCardId, cardRevision, storageRevision, loadedState.second, loaded, store, slotState)
    var refreshTrigger by remember { mutableIntStateOf(0) }
    var pendingConfirm by remember { mutableStateOf<Triple<List<DeclarativeAction>, String, DeclarativeEvalContext>?>(null) }
    val isWebReady = loaded?.record?.manifest?.runtime == CustomCardRuntime.WEBVIEW && loaded.record.meta.enabled
    val panelActive = panelExpanded && LocalPageViewportActive.current

    fun triggerCardRefresh() {
        CustomCardImageLoader.clearCache(item.customCardId)
        refreshTrigger++
    }

    suspend fun runChainSuspend(actions: List<DeclarativeAction>, evalCtx: DeclarativeEvalContext): Boolean {
        val card = loaded ?: return false
        return handleDeclarativeCardActionChain(
            context = context, store = store, repository = repository, card = card,
            actions = actions, evalCtx = evalCtx, cardId = item.customCardId,
            cardRevision = cardRevision, slotState = slotState,
            onRequestRefresh = ::triggerCardRefresh,
            onRequestExpandPod = { overlayHost?.requestAutoOpenPod(item.id) },
            onRequestHaptic = { haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove) },
            onRequestClosePanel = { latestClosePanel?.invoke() }
        )
    }

    fun launchChain(actions: List<DeclarativeAction>, evalCtx: DeclarativeEvalContext) {
        actionScope.launch { runChainSuspend(actions, evalCtx) }
    }

    BindCustomCardDataEffect(
        active = panelActive && !isEditMode && loaded?.record?.manifest?.runtime != CustomCardRuntime.WEBVIEW,
        loaded = loaded, propsJson = item.customCardPropsJson, refreshTrigger = refreshTrigger,
        store = store, repository = repository, slotState = slotState
    )
    BindDeclarativeLifecycleEffect(
        panelActive = panelActive, isEditMode = isEditMode, loaded = loaded,
        propsJson = item.customCardPropsJson, slotState = slotState, onRunChain = ::runChainSuspend
    )

    CompositionLocalProvider(LocalCustomCardImageRefreshNonce provides refreshTrigger) {
        CustomCardPopOutFrame(
            args = CustomCardHostArgs(
                item = item, loaded = loaded, isWebReady = isWebReady, panelActive = panelActive,
                isEditMode = isEditMode, store = store, repository = repository, slotState = slotState,
                onRefresh = ::triggerCardRefresh, onExpandPod = { overlayHost?.requestAutoOpenPod(item.id) },
                onAction = { action, evalCtx -> launchChain(listOf(action), evalCtx) },
                onActionChain = { list, confirmMsg, evalCtx ->
                    if (confirmMsg.isNotBlank()) pendingConfirm = Triple(list, confirmMsg, evalCtx)
                    else launchChain(list, evalCtx)
                }
            )
        )
    }
    pendingConfirm?.let { (actions, msg, evalCtx) ->
        com.example.globalminusone.ui.panel.PanelAlertDialog(
            onDismissRequest = { pendingConfirm = null },
            title = { Text("确认操作") },
            text = { Text(msg) },
            confirmButton = {
                com.example.globalminusone.ui.shared.GmoTonalButton(
                    tone = com.example.globalminusone.ui.shared.GmoButtonTone.PRIMARY,
                    onClick = { pendingConfirm = null; launchChain(actions, evalCtx) }
                ) { Text("确认") }
            },
            dismissButton = {
                com.example.globalminusone.ui.shared.GmoTextButton(
                    contentColor = com.example.globalminusone.theme.GmoTheme.colors.textSecondary,
                    onClick = { pendingConfirm = null }
                ) { Text("取消") }
            }
        )
    }
}

@Composable
private fun BindCustomCardStorageSyncEffect(
    cardId: String,
    cardRevision: Long,
    storageRevision: Long,
    loadedStorage: Map<String, String>,
    loaded: LoadedCustomCard?,
    store: CustomCardPackageStore,
    slotState: CustomCardSlotState
) {
    LaunchedEffect(loadedStorage) {
        if (slotState.viewState.storageValues.isEmpty() && loadedStorage.isNotEmpty()) {
            slotState.viewState = slotState.viewState.copy(storageValues = loadedStorage)
        }
    }
    LaunchedEffect(cardId, cardRevision, storageRevision, loaded) {
        if (storageRevision <= 0L || cardId.isBlank() || loaded == null) return@LaunchedEffect
        val hasStorage = CustomCardPermission.STORAGE in loaded.record.effectivePermissions()
        val latest = if (hasStorage) withContext(Dispatchers.IO) { store.readStorage(cardId) } else emptyMap()
        slotState.viewState = slotState.viewState.copy(storageValues = latest)
    }
}

@Composable
private fun rememberAsyncLoadedCustomCard(
    cardId: String,
    cardRevision: Long,
    store: CustomCardPackageStore
): Pair<LoadedCustomCard?, Map<String, String>> {
    val cachedEntry = remember(cardId, cardRevision) {
        if (cardId.isBlank()) null to emptyMap() else CustomCardPanelMemoryCache.getIfCurrent(cardId, cardRevision)
    }
    val state by produceState(
        initialValue = cachedEntry ?: (null to emptyMap()),
        key1 = cardId,
        key2 = cardRevision
    ) {
        if (cardId.isBlank()) {
            value = null to emptyMap()
        } else if (cachedEntry != null) {
            value = cachedEntry
        } else {
            value = null to emptyMap()
            val fresh = withContext(Dispatchers.IO) {
                val card = store.loadCard(cardId)
                val hasStorage = card?.record?.effectivePermissions()
                    ?.contains(CustomCardPermission.STORAGE) == true
                card to (if (hasStorage) store.readStorage(cardId) else emptyMap())
            }
            if (CustomCardStoreRegistry.currentCardRevision(cardId) == cardRevision) {
                CustomCardPanelMemoryCache.put(cardId, cardRevision, fresh.first, fresh.second)
                value = fresh
            }
        }
    }
    return state
}

private class CustomCardHostArgs(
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
    val onAction: (DeclarativeAction, DeclarativeEvalContext) -> Unit,
    val onActionChain: (List<DeclarativeAction>, String, DeclarativeEvalContext) -> Unit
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
        allowExplicitPodExpand = isWebReady || specHasExpandableUi(loaded?.spec),
        inlineContent = {
            if (isWebReady && loaded != null) {
                WebCustomCardInlineContainer(
                    item = item, loaded = loaded, slotMounted = !args.isEditMode,
                    webActive = args.panelActive && !podOpenForThis, store = args.store,
                    repository = args.repository, isEditMode = args.isEditMode,
                    reloadNonce = webReloadNonce, onReload = { webReloadNonce++ },
                    onExpandPod = args.onExpandPod, modifier = modifier
                )
            } else {
                CustomCardSlotBody(
                    item, loaded, args.slotState.viewState, args.isEditMode, false,
                    args.onRefresh, args.onExpandPod, args.onAction, args.onActionChain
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
                    args.onRefresh, {}, args.onAction, args.onActionChain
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
private fun BindDeclarativeLifecycleEffect(
    panelActive: Boolean,
    isEditMode: Boolean,
    loaded: LoadedCustomCard?,
    propsJson: String,
    slotState: CustomCardSlotState,
    onRunChain: suspend (List<DeclarativeAction>, DeclarativeEvalContext) -> Boolean
) {
    val latestRun by rememberUpdatedState(onRunChain)
    val enabledSpec = activeDeclarativeSpecOrNull(loaded, isEditMode)
    LaunchedEffect(panelActive, loaded, isEditMode, slotState, slotState.initialDataReady) {
        if (enabledSpec == null || loaded == null) {
            if (!panelActive) slotState.lastPanelActive = false
            return@LaunchedEffect
        }
        DeclarativeLifecycleCoordinator.runOrderedLifecycleStepChecked(
            panelActive = panelActive,
            initialDataReady = slotState.initialDataReady,
            onMountActions = enabledSpec.onMount,
            onPanelOpenActions = enabledSpec.onPanelOpen,
            slotState = slotState
        ) { actions ->
            latestRun(actions, buildSlotEvalContext(loaded, propsJson, slotState.viewState))
        }
    }
}

private fun activeDeclarativeSpecOrNull(
    loaded: LoadedCustomCard?,
    isEditMode: Boolean
): com.example.globalminusone.data.customcard.DeclarativeCardSpec? {
    if (isEditMode || loaded == null || !loaded.record.meta.enabled) return null
    if (loaded.record.manifest.runtime != CustomCardRuntime.DECLARATIVE) return null
    return loaded.spec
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
        val manifest = loaded.record.effectiveManifest()
        val spec = loaded.spec ?: return@LaunchedEffect
        val props = DeclarativeTemplateEvaluator.mergeProps(manifest, propsJson)
        val intervalSec = resolveRefreshIntervalSec(manifest.minRefreshSec, spec.refreshSec)
        val hostCallbacks = buildDeclarativeHostCallbacks(repository)
        while (isActive) {
            val (metrics, hostBindings) = withContext(Dispatchers.IO) {
                val baseMetrics = CustomCardHostGateway.readHostMetrics(context, manifest) {
                    repository.currentForegroundPackage.value
                }
                val extraBindings = DeclarativeHostActionExecutor.readDeclarativeHostBindings(
                    context = context,
                    manifest = manifest,
                    callbacks = hostCallbacks
                )
                baseMetrics to extraBindings
            }
            val mergedMetrics = linkedMapOf<String, String>().apply {
                putAll(metrics)
                putAll(hostBindings.extras)
            }
            slotState.viewState = slotState.viewState.copy(
                hostMetrics = mergedMetrics,
                hostLists = hostBindings.lists
            )
            slotState.localBindingsReady = true
            spec.dataSource?.let { source ->
                refreshRemoteDataIfNeeded(source, manifest, props, mergedMetrics, slotState, store)
            }
            slotState.initialDataReady = true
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
    onAction: (DeclarativeAction, DeclarativeEvalContext) -> Unit,
    onActionChain: (List<DeclarativeAction>, String, DeclarativeEvalContext) -> Unit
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
    val evalCtx = buildSlotEvalContext(card, item.customCardPropsJson, viewState)
    val nodes = if (isPodView && spec.expandedBody.isNotEmpty()) spec.body + spec.expandedBody else spec.body
    val bodyScroll = rememberScrollState()
    val canScrollBody = !isEditMode && (bodyScroll.canScrollForward || bodyScroll.canScrollBackward)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .ownPanelScrollGestures(
                enabled = canScrollBody,
                canScrollVertically = { dy ->
                    if (dy < 0f) bodyScroll.canScrollForward else bodyScroll.canScrollBackward
                },
                axis = PanelGestureAxis.Vertical
            )
            .verticalScroll(bodyScroll, enabled = canScrollBody, flingBehavior = rememberPanelFlingBehavior())
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        if (!isPodView && !spec.hideHeader) {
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
        DeclarativeNodeList(
            nodes = nodes, ctx = evalCtx, colors = colors, isEditMode = isEditMode,
            onAction = onAction, cardDir = card.cardDir, onActionChain = onActionChain,
            manifest = card.record.effectiveManifest()
        )
    }
}
