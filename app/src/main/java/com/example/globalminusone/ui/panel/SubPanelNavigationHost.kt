package com.example.globalminusone.ui.panel

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.operations.SubPanelConfig
import com.example.globalminusone.data.operations.SubPanelNavStack
import com.example.globalminusone.data.policy.ActivePanelSession
import com.example.globalminusone.data.policy.PanelOpenPageMode
import com.example.globalminusone.data.policy.resolveInitialSubPanelStack
import com.example.globalminusone.data.policy.resolvePanelOpenTarget
import com.example.globalminusone.data.policy.resolveSubPanelEntryPageMemory
import com.example.globalminusone.data.policy.resolveSubPanelStackForId
import com.example.globalminusone.data.recordSubPanelLastPage
import com.example.globalminusone.ui.AppIcons as Icons
import com.example.globalminusone.data.SubPanelTransitionStyle
import com.example.globalminusone.ui.motion.AnimatedOverlayTarget
import com.example.globalminusone.ui.motion.SubPanelPortalTransform
import com.example.globalminusone.ui.motion.SubPanelTransitionDirection
import com.example.globalminusone.ui.motion.computeSubPanelPortalTransform
import com.example.globalminusone.ui.motion.subPanelPortalSpring
import com.example.globalminusone.ui.panel.editor.SubPanelEditorModal
import com.example.globalminusone.ui.panel.layout.resolveTransitionCompositingStrategy

/** Owns sub-panel stack navigation, portal anchor transition state, per-scope page memory, and editor target. */
internal class SubPanelNavigationController(
    private val repository: MinusOneRepository,
    private val overlayPortal: PanelOverlayPortalState,
    private val onScopeWillChange: () -> Unit = {},
    private val clockMs: () -> Long = { android.os.SystemClock.uptimeMillis() },
    private val signalReader: (String) -> com.example.globalminusone.data.policy.ScenarioRuntimeSignals = {
        com.example.globalminusone.data.policy.ScenarioRuntimeSignals(foregroundPackage = it)
    }
) {
    var stack by mutableStateOf(resolveInitialSubPanelStack(repository.state.value))
        private set
    var sessionRootSubPanelId by mutableStateOf<String?>(null)
        private set
    var editingSubPanelId by mutableStateOf<String?>(null)
        private set
    var transitionSequence by mutableIntStateOf(0)
        private set
    var transitionDirection by mutableStateOf(SubPanelTransitionDirection.NONE)
        private set
    var transitionAnchorBounds by mutableStateOf<Rect?>(null)
        private set

    private var pageMemory by mutableStateOf(
        resolveInitialPageMemory(repository.state.value, stack)
    )
    private var suppressPageAnimUntilMs: Long = 0L

    fun shouldSnapPageTransition(): Boolean =
        clockMs() <= suppressPageAnimUntilMs

    fun canPop(): Boolean = if (sessionRootSubPanelId != null) stack.depth > 1 else stack.depth > 0

    fun isAtSessionRoot(): Boolean =
        sessionRootSubPanelId != null && stack.depth == 1 && stack.currentId == sessionRootSubPanelId

    fun activeSubPanel(subPanels: List<SubPanelConfig>): SubPanelConfig? =
        stack.currentId?.let { targetId -> subPanels.firstOrNull { it.id == targetId } }

    private fun prepareScopeTransition(clearTransition: Boolean = true) {
        overlayPortal.clear()
        onScopeWillChange()
        editingSubPanelId = null
        if (clearTransition) {
            transitionDirection = SubPanelTransitionDirection.NONE
            transitionAnchorBounds = null
        }
    }

    fun pruneMissing(validIds: Set<String>) {
        val rootCleared = sessionRootSubPanelId != null && sessionRootSubPanelId !in validIds
        if (rootCleared) {
            sessionRootSubPanelId = null
        }
        val nextStack = stack.pruneMissing(validIds)
        if (nextStack != stack || rootCleared) {
            if (nextStack.currentId != stack.currentId) {
                prepareScopeTransition(clearTransition = true)
            } else {
                transitionDirection = SubPanelTransitionDirection.NONE
                transitionAnchorBounds = null
            }
            stack = nextStack
            alignCurrentPageToScope(nextStack.currentId.orEmpty())
        }
        pageMemory = pageMemory.filterKeys { it.isEmpty() || it in validIds }
        if (editingSubPanelId != null && editingSubPanelId !in validIds) editingSubPanelId = null
    }

    private fun persistCurrentScopePageMemory(scopeId: String = stack.currentId.orEmpty()) {
        val latest = repository.state.value
        val curPage = latest.pages.getOrNull(latest.currentPageIndex) ?: return
        if (curPage.subPanelId != scopeId) return
        pageMemory = pageMemory + (scopeId to curPage.id)
        if (scopeId.isNotEmpty()) {
            repository.recordSubPanelLastPage(scopeId, curPage.id)
        }
    }

    private fun resolveTargetPageIndexForScope(
        state: com.example.globalminusone.data.GlobalMinusOneState,
        targetScopeId: String
    ): Int {
        val owned = state.pages.withIndex().filter { it.value.subPanelId == targetScopeId }
        if (owned.isEmpty()) return -1
        val validIds = owned.mapTo(HashSet()) { it.value.id }
        val sub = targetScopeId.takeIf { it.isNotEmpty() }?.let { id ->
            state.subPanels.firstOrNull { it.id == id }
        }
        val preferredId = listOfNotNull(
            sub?.lockedOpenPageId?.takeIf { sub.openPageMode == PanelOpenPageMode.LOCKED_PAGE },
            pageMemory[targetScopeId]
        ).firstOrNull { it.isNotBlank() && it in validIds }
        return owned.firstOrNull { it.value.id == preferredId }?.index ?: owned.first().index
    }

    private fun alignCurrentPageToScope(targetScopeId: String) {
        val latest = repository.state.value
        val curPage = latest.pages.getOrNull(latest.currentPageIndex)
        if (curPage == null || curPage.subPanelId != targetScopeId) {
            val targetIdx = resolveTargetPageIndexForScope(latest, targetScopeId)
            if (targetIdx >= 0 && targetIdx != latest.currentPageIndex) {
                repository.setCurrentPageIndex(targetIdx)
            }
        }
    }

    fun switchScope(currentScopeId: String, nextScopeId: String, nextStack: SubPanelNavStack) {
        prepareScopeTransition(clearTransition = false)
        persistCurrentScopePageMemory(currentScopeId)
        val latest = repository.state.value
        val targetIdx = resolveTargetPageIndexForScope(latest, nextScopeId)
        stack = nextStack
        if (targetIdx >= 0 && targetIdx != latest.currentPageIndex) {
            repository.setCurrentPageIndex(targetIdx)
        }
    }

    fun open(currentScopeId: String, targetSubId: String, anchorBounds: Rect? = null) {
        val latest = repository.state.value
        val validIds = latest.subPanels.mapTo(HashSet()) { it.id }
        val nextStack = stack.push(targetSubId, validIds)
        if (nextStack != stack) {
            transitionDirection = SubPanelTransitionDirection.ENTER_FROM_CARD
            transitionAnchorBounds = anchorBounds
            transitionSequence += 1
            switchScope(currentScopeId, nextStack.currentId.orEmpty(), nextStack)
        }
    }

    private fun applyOpenTarget(
        latest: com.example.globalminusone.data.GlobalMinusOneState,
        target: com.example.globalminusone.data.policy.PanelOpenPageTarget
    ) {
        if (target.subPanelStack != stack) {
            prepareScopeTransition(clearTransition = true)
            stack = target.subPanelStack
            pageMemory = pageMemory + resolveSubPanelEntryPageMemory(latest, target.subPanelStack)
        }
        if (target.pageIndex != latest.currentPageIndex) {
            suppressPageAnimUntilMs = clockMs() + 180L
            repository.setCurrentPageIndex(target.pageIndex)
        }
    }

    fun applySession(session: ActivePanelSession) {
        val latest = repository.state.value
        val rootId = session.boundSubPanelId?.takeIf { id ->
            session.rootMode && id.isNotBlank() && latest.subPanels.any { it.id == id }
        }
        if (rootId == null) {
            val prevRootId = sessionRootSubPanelId
            if (prevRootId != null) {
                persistCurrentScopePageMemory(stack.currentId.orEmpty())
                sessionRootSubPanelId = null
                val latestAfter = repository.state.value
                val pkg = repository.currentForegroundPackage.value
                val target = resolvePanelOpenTarget(latestAfter, pkg, signalReader(pkg))
                if (target != null) {
                    applyOpenTarget(latestAfter, target)
                } else {
                    if (stack.depth > 0) {
                        prepareScopeTransition(clearTransition = true)
                        stack = SubPanelNavStack()
                    }
                    suppressPageAnimUntilMs = clockMs() + 180L
                    alignCurrentPageToScope("")
                }
                return
            }
            sessionRootSubPanelId = null
            reconcileActiveScope(applyLocked = true)
            return
        }
        val currentScopeId = stack.currentId.orEmpty()
        if (currentScopeId != rootId) {
            persistCurrentScopePageMemory(currentScopeId)
        }
        val latestAfterSave = repository.state.value
        sessionRootSubPanelId = rootId
        val rootStack = SubPanelNavStack(listOf(rootId))
        if (stack != rootStack) {
            prepareScopeTransition(clearTransition = true)
            stack = rootStack
        }
        val sub = latestAfterSave.subPanels.firstOrNull { it.id == rootId }
        val ownedPages = latestAfterSave.pages.withIndex().filter { it.value.subPanelId == rootId }
        if (ownedPages.isEmpty()) return
        val desiredId = resolveSubPanelLandingPageId(sub, ownedPages, session, pageMemory)
        val targetIdx = ownedPages.firstOrNull { it.value.id == desiredId }?.index ?: ownedPages.first().index
        if (targetIdx != latestAfterSave.currentPageIndex) {
            suppressPageAnimUntilMs = clockMs() + 180L
            repository.setCurrentPageIndex(targetIdx)
        }
    }

    fun openSubPanelEditor(subPanelId: String): Boolean {
        val latest = repository.state.value
        if (subPanelId.isBlank() || latest.advancedConfig.layoutLocked) return false
        if (latest.subPanels.none { it.id == subPanelId }) return false
        editingSubPanelId = subPanelId
        return true
    }

    fun dismissSubPanelEditor() {
        editingSubPanelId = null
    }

    fun onLayoutLocked() {
        editingSubPanelId = null
    }

    fun deleteSubPanel(currentScopeId: String, targetSubPanelId: String): Boolean {
        if (targetSubPanelId.isBlank() || editingSubPanelId != targetSubPanelId) return false
        if (!repository.deleteSubPanel(targetSubPanelId)) return false
        onSubPanelDeleted(currentScopeId, targetSubPanelId)
        return true
    }

    fun onSubPanelDeleted(currentScopeId: String, deletedSubPanelId: String) {
        if (deletedSubPanelId.isBlank()) return
        val rootCleared = sessionRootSubPanelId == deletedSubPanelId
        if (rootCleared) {
            sessionRootSubPanelId = null
        }
        if (editingSubPanelId == deletedSubPanelId) {
            editingSubPanelId = null
        }
        val nextStack = SubPanelNavStack(stack.stack.filterNot { it == deletedSubPanelId })
        if (stack.currentId == deletedSubPanelId) {
            transitionDirection = SubPanelTransitionDirection.NONE
            transitionAnchorBounds = null
            switchScope(currentScopeId, nextStack.currentId.orEmpty(), nextStack)
        } else if (nextStack != stack || rootCleared) {
            stack = nextStack
            alignCurrentPageToScope(nextStack.currentId.orEmpty())
        }
        pageMemory = pageMemory - deletedSubPanelId
    }

    fun pop(currentScopeId: String): Boolean {
        if (!canPop()) return false
        val parentStack = stack.pop()
        transitionDirection = SubPanelTransitionDirection.EXIT_TO_PARENT
        transitionAnchorBounds = null
        transitionSequence += 1
        switchScope(currentScopeId, parentStack.currentId.orEmpty(), parentStack)
        return true
    }

    fun onPanelClosed() {
        editingSubPanelId = null
        transitionDirection = SubPanelTransitionDirection.NONE
        transitionAnchorBounds = null
        suppressPageAnimUntilMs = 0L
        persistCurrentScopePageMemory(stack.currentId.orEmpty())
        if (sessionRootSubPanelId != null) {
            return
        }
        reconcileActiveScope(applyLocked = true)
    }

    fun applyOpenPagePolicyIfLocked() = reconcileActiveScope(applyLocked = true)

    /** Resets transient session-root & page memory after a backup or config-code restore. */
    fun onConfigurationRestored(applyLocked: Boolean) {
        val latest = repository.state.value
        prepareScopeTransition(clearTransition = true)
        sessionRootSubPanelId = null
        val restoredStack = resolveInitialSubPanelStack(latest)
        stack = restoredStack
        pageMemory = resolveInitialPageMemory(latest, restoredStack)
        suppressPageAnimUntilMs = clockMs() + 180L
        reconcileActiveScope(applyLocked = applyLocked)
    }

    fun reconcileActiveScope(applyLocked: Boolean = true) {
        if (sessionRootSubPanelId != null) return
        val latest = repository.state.value
        val pkg = repository.currentForegroundPackage.value
        val target = if (applyLocked) resolvePanelOpenTarget(latest, pkg, signalReader(pkg)) else null
        if (target != null) {
            applyOpenTarget(latest, target)
            return
        }
        if (latest.advancedConfig.panelOpenPageMode == com.example.globalminusone.data.policy.PanelOpenPageMode.LAST_VISITED) {
            val activeSubId = latest.pages.getOrNull(latest.currentPageIndex)?.subPanelId.orEmpty()
            if (activeSubId != stack.currentId.orEmpty()) {
                val restoredStack = resolveSubPanelStackForId(latest, activeSubId)
                prepareScopeTransition(clearTransition = true)
                stack = restoredStack
                pageMemory = pageMemory + resolveSubPanelEntryPageMemory(latest, restoredStack)
            }
        }
    }
}

private fun resolveInitialPageMemory(
    state: com.example.globalminusone.data.GlobalMinusOneState,
    stack: SubPanelNavStack
): Map<String, String> {
    val persisted = buildMap {
        for (sub in state.subPanels) {
            if (sub.id.isNotBlank() && sub.lastPageId.isNotBlank()) {
                put(sub.id, sub.lastPageId)
            }
        }
    }
    return persisted + resolveSubPanelEntryPageMemory(state, stack)
}

private fun resolveSubPanelLandingPageId(
    sub: SubPanelConfig?,
    ownedPages: List<IndexedValue<com.example.globalminusone.data.PageConfig>>,
    session: ActivePanelSession,
    memory: Map<String, String>
): String {
    val rootId = sub?.id.orEmpty()
    val valid = ownedPages.mapTo(HashSet()) { it.value.id }
    val remembered = memory[rootId]
    val candidates = listOfNotNull(
        session.initialPageId,
        sub?.lockedOpenPageId?.takeIf { sub.openPageMode == PanelOpenPageMode.LOCKED_PAGE },
        sub?.lastPageId,
        remembered
    )
    return candidates.firstOrNull { it.isNotBlank() && it in valid } ?: ownedPages.first().value.id
}

@Composable
internal fun rememberSubPanelNavigationController(
    repository: MinusOneRepository,
    overlayPortal: PanelOverlayPortalState,
    onScopeWillChange: () -> Unit = {}
): SubPanelNavigationController {
    val appContext = androidx.compose.ui.platform.LocalContext.current.applicationContext
    return remember(repository, overlayPortal, appContext) {
        SubPanelNavigationController(repository, overlayPortal, onScopeWillChange) { pkg ->
            com.example.globalminusone.system.ScenarioSignalProbe.readSignals(appContext, pkg)
        }
    }
}

internal fun resolveSubPanelPortalProgress(
    sequence: Int,
    startedSequence: Int,
    direction: SubPanelTransitionDirection,
    animMs: Int,
    animatedValue: Float
): Float = when {
    sequence == 0 || direction == SubPanelTransitionDirection.NONE || animMs <= 0 -> 1f
    startedSequence != sequence -> 0f
    else -> animatedValue
}

@Composable
internal fun rememberSubPanelPortalProgress(
    controller: SubPanelNavigationController,
    animMs: Int
): () -> Float {
    val anim = remember { Animatable(1f) }
    var startedSequence by remember { mutableIntStateOf(controller.transitionSequence) }
    LaunchedEffect(controller.transitionSequence) {
        val seq = controller.transitionSequence
        if (seq == 0 ||
            controller.transitionDirection == SubPanelTransitionDirection.NONE ||
            animMs <= 0
        ) {
            anim.snapTo(1f)
            startedSequence = seq
        } else {
            anim.snapTo(0f)
            startedSequence = seq
            anim.animateTo(1f, subPanelPortalSpring(animMs, controller.transitionDirection))
        }
    }
    return {
        resolveSubPanelPortalProgress(
            sequence = controller.transitionSequence,
            startedSequence = startedSequence,
            direction = controller.transitionDirection,
            animMs = animMs,
            animatedValue = anim.value
        )
    }
}

internal fun GraphicsLayerScope.applyPanelWithSubPanelPortal(
    baseTranslationX: Float,
    baseTranslationY: Float = 0f,
    baseAlpha: Float,
    portalProgress: Float,
    direction: SubPanelTransitionDirection,
    anchorBounds: Rect?,
    panelBounds: Rect,
    style: SubPanelTransitionStyle = SubPanelTransitionStyle.PORTAL_EXPAND
) {
    val portal: SubPanelPortalTransform = computeSubPanelPortalTransform(
        progress = portalProgress,
        direction = direction,
        anchorBounds = anchorBounds,
        panelBounds = panelBounds,
        style = style
    )
    val finalAlpha = (baseAlpha * portal.alpha).coerceIn(0f, 1f)
    scaleX = portal.scale
    scaleY = portal.scale
    translationX = baseTranslationX + portal.translationX
    translationY = baseTranslationY + portal.translationY
    alpha = finalAlpha
    compositingStrategy = resolveTransitionCompositingStrategy(finalAlpha)
}

internal fun Modifier.subPanelPortalRim(
    progressProvider: () -> Float,
    direction: SubPanelTransitionDirection,
    accentColor: Color,
    cornerRadius: Dp,
    style: SubPanelTransitionStyle = SubPanelTransitionStyle.PORTAL_EXPAND
): Modifier = drawWithContent {
    drawContent()
    if (direction == SubPanelTransitionDirection.ENTER_FROM_CARD && style == SubPanelTransitionStyle.PORTAL_EXPAND) {
        val p = progressProvider().coerceIn(0f, 1f)
        val rimAlpha = ((1f - p) * 0.55f).coerceIn(0f, 0.55f)
        if (rimAlpha > 0.01f) {
            val radiusPx = cornerRadius.toPx()
            drawRoundRect(
                color = accentColor.copy(alpha = rimAlpha),
                cornerRadius = CornerRadius(radiusPx, radiusPx),
                style = Stroke(width = 2.dp.toPx())
            )
        }
    }
}

@Composable
internal fun SubPanelHeaderPill(
    subPanel: SubPanelConfig,
    isEditMode: Boolean,
    pillDivider: Color,
    palette: PanelPalette,
    onExitSubPanel: () -> Unit,
    onOpenSettings: () -> Unit
) {
    Row(
        Modifier.height(36.dp).padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            Modifier
                .clip(RoundedCornerShape(10.dp))
                .clickable(enabled = !isEditMode, onClick = onExitSubPanel)
                .height(32.dp)
                .padding(horizontal = 8.dp)
                .semantics { contentDescription = "返回上级面板" },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Icon(Icons.Rounded.ArrowBack, null, Modifier.size(16.dp), tint = palette.accent)
            Text(
                subPanel.name,
                color = palette.textPrimary,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = 104.dp)
            )
        }
        Box(Modifier.width(0.8.dp).height(16.dp).background(pillDivider))
        IconButton(
            onClick = onOpenSettings,
            enabled = !isEditMode,
            modifier = Modifier.size(32.dp)
        ) {
            Icon(Icons.Rounded.Settings, contentDescription = "子面板设置", modifier = Modifier.size(15.dp), tint = palette.accent)
        }
    }
}

@Composable
internal fun SubPanelEditorOverlayHost(
    controller: SubPanelNavigationController,
    pages: List<com.example.globalminusone.data.PageConfig>,
    subPanels: List<SubPanelConfig>,
    currentScopeId: String,
    currentTruePageIndex: Int,
    animMs: Int,
    repository: MinusOneRepository,
    onRegisterDismissHandler: (((() -> Unit)?) -> Unit)? = null
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val targetSubPanel = controller.editingSubPanelId?.let { targetSubId ->
        subPanels.firstOrNull { it.id == targetSubId }
    }
    AnimatedOverlayTarget(
        targetState = targetSubPanel,
        animMs = animMs,
        keyOf = { it.id }
    ) { modalSubPanel ->
        val ownedPages = pages.withIndex()
            .filter { it.value.subPanelId == modalSubPanel.id }
            .map { it.index to it.value }
        SubPanelEditorModal(
            subPanel = modalSubPanel,
            ownedPages = ownedPages,
            currentTruePageIndex = currentTruePageIndex,
            repository = repository,
            onSelectPage = { trueIdx ->
                if (trueIdx != repository.state.value.currentPageIndex) {
                    repository.setCurrentPageIndex(trueIdx)
                }
            },
            onDeleteSubPanel = {
                if (!controller.deleteSubPanel(currentScopeId, modalSubPanel.id)) {
                    android.widget.Toast.makeText(
                        context,
                        "删除子面板失败，请检查布局锁定状态后重试",
                        android.widget.Toast.LENGTH_SHORT
                    ).show()
                }
            },
            onRegisterDismissHandler = onRegisterDismissHandler,
            onDismiss = { controller.dismissSubPanelEditor() }
        )
    }
}
