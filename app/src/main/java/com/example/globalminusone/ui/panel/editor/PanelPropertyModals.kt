package com.example.globalminusone.ui.panel.editor

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.NonRestartableComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.globalminusone.core.back.OverlayBackRegistry
import com.example.globalminusone.data.ComponentItem
import com.example.globalminusone.data.ComponentOrientation
import com.example.globalminusone.data.ComponentType
import com.example.globalminusone.data.ContainerLayoutType
import com.example.globalminusone.data.LayoutMutationResult
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.PageLayoutType
import com.example.globalminusone.data.operations.componentPath
import com.example.globalminusone.data.operations.findComponent
import com.example.globalminusone.data.policy.LauncherCardPresentationMode
import com.example.globalminusone.data.policy.WidgetBindingPolicy
import com.example.globalminusone.data.policy.containerRowGapDp
import com.example.globalminusone.data.policy.defaultGridSpanForOrientation
import com.example.globalminusone.data.policy.isSliderBarType
import com.example.globalminusone.data.policy.parseCardPresentationMode
import com.example.globalminusone.data.policy.supportsVerticalOrientation
import com.example.globalminusone.data.policy.withCardPresentationMode
import com.example.globalminusone.data.state.PanelComponentEditSlice
import com.example.globalminusone.data.state.toPanelComponentEditSlice
import com.example.globalminusone.data.style.GmoMetricsDp
import com.example.globalminusone.system.file.PanelFileBrowser
import com.example.globalminusone.theme.GmoColors
import com.example.globalminusone.theme.GmoTheme
import com.example.globalminusone.theme.GmoTypography
import com.example.globalminusone.ui.AppIcons as Icons
import com.example.globalminusone.ui.collectDistinctStateSlice
import com.example.globalminusone.ui.panel.LocalFolderReturnState
import com.example.globalminusone.ui.panel.LocalPanelActions
import com.example.globalminusone.ui.panel.LocalPanelModalHostOrNull
import com.example.globalminusone.ui.panel.LocalPanelPalette
import com.example.globalminusone.ui.panel.PanelAlertDialog
import com.example.globalminusone.ui.panel.PanelBackEffect
import com.example.globalminusone.ui.panel.PanelPalette
import com.example.globalminusone.ui.panel.cards.RadioControlSettings
import com.example.globalminusone.ui.panel.currentPanelOverlayTokens
import com.example.globalminusone.ui.panel.shell.InspectorSheetConfig
import com.example.globalminusone.ui.panel.shell.InspectorSheetContainer
import com.example.globalminusone.ui.panel.shell.LocalInspectorHintHandler
import com.example.globalminusone.ui.shared.GmoCollapsibleSummaryCard
import com.example.globalminusone.ui.shared.GmoCompactSwitch
import com.example.globalminusone.ui.shared.GmoDestructivePill
import com.example.globalminusone.ui.shared.GmoFooterBar
import com.example.globalminusone.ui.shared.GmoHairlineDivider
import com.example.globalminusone.ui.shared.GmoSectionCaption
import com.example.globalminusone.ui.shared.GmoSectionCard
import com.example.globalminusone.ui.shared.GmoTabItem
import com.example.globalminusone.ui.shared.GmoUnderlineTabBar
import com.example.globalminusone.ui.shared.activityEntryRequestsOrNull
import com.example.globalminusone.ui.shared.clickableWithHint
import com.example.globalminusone.ui.shared.gmoDragPeekChromeFade
import kotlinx.coroutines.delay
import kotlin.properties.ReadWriteProperty
import kotlin.reflect.KProperty

internal class ComponentEditDraft(private val baseline: ComponentItem) {
    private val touched = mutableSetOf<String>()

    private fun <T> tracked(key: String, initial: T): ReadWriteProperty<Any?, T> = object : ReadWriteProperty<Any?, T> {
        private var state by mutableStateOf(initial)
        override fun getValue(thisRef: Any?, property: KProperty<*>): T = state
        override fun setValue(thisRef: Any?, property: KProperty<*>, value: T) {
            if (value != state) {
                touched += key
                state = value
            }
        }
    }

    private fun trackedInt(key: String, initial: Int): ReadWriteProperty<Any?, Int> = object : ReadWriteProperty<Any?, Int> {
        private var state by mutableIntStateOf(initial)
        override fun getValue(thisRef: Any?, property: KProperty<*>): Int = state
        override fun setValue(thisRef: Any?, property: KProperty<*>, value: Int) {
            if (value != state) {
                touched += key
                state = value
            }
        }
    }

    private val spacingState = mutableStateOf(
        listOf(
            baseline.paddingTopDp, baseline.paddingBottomDp, baseline.paddingLeftDp, baseline.paddingRightDp,
            baseline.marginTopDp, baseline.marginBottomDp, baseline.marginLeftDp, baseline.marginRightDp
        )
    )
    var spacing: List<Int>
        get() = spacingState.value
        set(next) {
            val prev = spacingState.value
            for (i in 0 until 8) {
                if (next.getOrNull(i) != prev.getOrNull(i)) touched += "spacing_$i"
            }
            spacingState.value = next
        }

    var containerLayout by tracked("containerLayout", baseline.containerLayout)
    var containerColumns by trackedInt("containerColumns", baseline.containerColumns)
    var popupWidth by trackedInt("popupWidth", baseline.containerPopupWidthDp)
    var popupHeight by trackedInt("popupHeight", baseline.containerPopupHeightDp)
    var itemSize by trackedInt("itemSize", baseline.containerItemSizeDp)
    var iconSize by trackedInt("iconSize", baseline.containerIconSizeDp)
    private val initialSavedRowGap = baseline.containerRowGapDp
    private val initialEffectiveRowGap = containerRowGapDp(baseline)
    var itemGap by trackedInt("itemGap", baseline.containerItemGapDp)
    var rowGap by trackedInt("rowGap", initialEffectiveRowGap)
    var itemPaddingVertical by trackedInt("itemPaddingVertical", baseline.containerItemPaddingVerticalDp)
    var iconLabelGap by trackedInt("iconLabelGap", baseline.containerIconLabelGapDp)
    var x by trackedInt("x", baseline.x)
    var y by trackedInt("y", baseline.y)
    var w by trackedInt("w", baseline.w)
    var h by trackedInt("h", baseline.h)
    var gridSpanX by trackedInt("gridSpanX", baseline.gridSpanX)
    var gridSpanY by trackedInt("gridSpanY", baseline.gridSpanY)
    var cornerRadius by trackedInt("cornerRadius", baseline.cornerRadiusDp)
    var rotation by trackedInt("rotation", baseline.rotationDeg)
    var showTitle by tracked("showTitle", baseline.showTitle)
    var containerCompact by tracked("containerCompact", baseline.containerCompact)
    var autoHeight by tracked("autoHeight", baseline.autoHeight)
    var titleText by tracked("titleText", baseline.title)
    var iconUri by tracked("iconUri", baseline.iconUri)
    var textContent by tracked("textContent", baseline.textContent)
    var intentUri by tracked("intentUri", baseline.intentUri)
    var markdownUri by tracked("markdownUri", baseline.markdownUri)
    var markdownFileTemplate by tracked("markdownFileTemplate", baseline.markdownFileTemplate)
    var markdownEntryTemplate by tracked("markdownEntryTemplate", baseline.markdownEntryTemplate)
    var subPanelId by tracked("subPanelId", baseline.subPanelId)
    var customCardId by tracked("customCardId", baseline.customCardId)
    var customCardPropsJson by tracked("customCardPropsJson", baseline.customCardPropsJson)
    var appLaunchMode by tracked("appLaunchMode", baseline.appLaunchMode)
    var orientation by tracked("orientation", baseline.orientation)
    var selectedBgColor by tracked("selectedBgColor", baseline.bgColorHex)
    var bgAlphaPercent by trackedInt("bgAlphaPercent", baseline.bgAlphaPercent)
    var selectedTextColor by tracked("selectedTextColor", baseline.textColorHex)
    var textAlphaPercent by trackedInt("textAlphaPercent", baseline.textAlphaPercent)
    var childrenLayoutMutated by mutableStateOf(false)

    fun hasAnyChangesComparedToBaseline(): Boolean =
        childrenLayoutMutated || applyTo(baseline) != baseline

    internal data class DraftSnapshot(
        val touchedKeys: Set<String>,
        val item: ComponentItem,
        val rowGapValue: Int,
        val childrenLayoutMutated: Boolean
    )

    fun captureSnapshot(): DraftSnapshot = DraftSnapshot(
        touchedKeys = touched.toSet(),
        item = applyTo(baseline),
        rowGapValue = rowGap,
        childrenLayoutMutated = childrenLayoutMutated
    )

    fun restoreSnapshot(snapshot: DraftSnapshot) {
        val snap = snapshot.item
        spacing = listOf(
            snap.paddingTopDp, snap.paddingBottomDp, snap.paddingLeftDp, snap.paddingRightDp,
            snap.marginTopDp, snap.marginBottomDp, snap.marginLeftDp, snap.marginRightDp
        )
        containerLayout = snap.containerLayout
        containerColumns = snap.containerColumns
        popupWidth = snap.containerPopupWidthDp
        popupHeight = snap.containerPopupHeightDp
        itemSize = snap.containerItemSizeDp
        iconSize = snap.containerIconSizeDp
        itemGap = snap.containerItemGapDp
        rowGap = snapshot.rowGapValue
        itemPaddingVertical = snap.containerItemPaddingVerticalDp
        iconLabelGap = snap.containerIconLabelGapDp
        x = snap.x
        y = snap.y
        w = snap.w
        h = snap.h
        gridSpanX = snap.gridSpanX
        gridSpanY = snap.gridSpanY
        cornerRadius = snap.cornerRadiusDp
        rotation = snap.rotationDeg
        showTitle = snap.showTitle
        containerCompact = snap.containerCompact
        autoHeight = snap.autoHeight
        titleText = snap.title
        iconUri = snap.iconUri
        textContent = snap.textContent
        intentUri = snap.intentUri
        markdownUri = snap.markdownUri
        markdownFileTemplate = snap.markdownFileTemplate
        markdownEntryTemplate = snap.markdownEntryTemplate
        subPanelId = snap.subPanelId
        customCardId = snap.customCardId
        customCardPropsJson = snap.customCardPropsJson
        appLaunchMode = snap.appLaunchMode
        orientation = snap.orientation
        selectedBgColor = snap.bgColorHex
        bgAlphaPercent = snap.bgAlphaPercent
        selectedTextColor = snap.textColorHex
        textAlphaPercent = snap.textAlphaPercent
        childrenLayoutMutated = snapshot.childrenLayoutMutated
        touched.clear()
        touched.addAll(snapshot.touchedKeys)
    }

    private fun <T> pick(key: String, edited: T, current: T): T = if (key in touched) edited else current

    fun applyTo(comp: ComponentItem): ComponentItem = comp.copy(
        x = pick("x", x, comp.x), y = pick("y", y, comp.y), w = pick("w", w, comp.w), h = pick("h", h, comp.h),
        cornerRadiusDp = pick("cornerRadius", cornerRadius, comp.cornerRadiusDp),
        rotationDeg = pick("rotation", rotation, comp.rotationDeg),
        showTitle = pick("showTitle", showTitle, comp.showTitle),
        containerCompact = pick("containerCompact", containerCompact, comp.containerCompact),
        containerColumns = pick("containerColumns", containerColumns, comp.containerColumns),
        containerLayout = pick("containerLayout", containerLayout, comp.containerLayout),
        containerPopupWidthDp = pick("popupWidth", popupWidth, comp.containerPopupWidthDp),
        containerPopupHeightDp = pick("popupHeight", popupHeight, comp.containerPopupHeightDp),
        containerItemSizeDp = pick("itemSize", itemSize, comp.containerItemSizeDp),
        containerIconSizeDp = pick("iconSize", iconSize, comp.containerIconSizeDp),
        containerItemGapDp = pick("itemGap", itemGap, comp.containerItemGapDp),
        containerRowGapDp = if ("rowGap" in touched) {
            if (rowGap == initialEffectiveRowGap) initialSavedRowGap else rowGap
        } else comp.containerRowGapDp,
        containerItemPaddingVerticalDp = pick("itemPaddingVertical", itemPaddingVertical, comp.containerItemPaddingVerticalDp),
        containerIconLabelGapDp = pick("iconLabelGap", iconLabelGap, comp.containerIconLabelGapDp),
        gridSpanX = pick("gridSpanX", gridSpanX, comp.gridSpanX), gridSpanY = pick("gridSpanY", gridSpanY, comp.gridSpanY),
        paddingTopDp = pick("spacing_0", spacing[0], comp.paddingTopDp),
        paddingBottomDp = pick("spacing_1", spacing[1], comp.paddingBottomDp),
        paddingLeftDp = pick("spacing_2", spacing[2], comp.paddingLeftDp),
        paddingRightDp = pick("spacing_3", spacing[3], comp.paddingRightDp),
        marginTopDp = pick("spacing_4", spacing[4], comp.marginTopDp),
        marginBottomDp = pick("spacing_5", spacing[5], comp.marginBottomDp),
        marginLeftDp = pick("spacing_6", spacing[6], comp.marginLeftDp),
        marginRightDp = pick("spacing_7", spacing[7], comp.marginRightDp),
        autoHeight = pick("autoHeight", autoHeight, comp.autoHeight),
        title = pick("titleText", titleText, comp.title),
        iconUri = pick("iconUri", iconUri, comp.iconUri),
        textContent = pick("textContent", textContent, comp.textContent),
        intentUri = pick("intentUri", intentUri, comp.intentUri), markdownUri = pick("markdownUri", markdownUri, comp.markdownUri),
        markdownFileTemplate = pick("markdownFileTemplate", markdownFileTemplate, comp.markdownFileTemplate),
        markdownEntryTemplate = pick("markdownEntryTemplate", markdownEntryTemplate, comp.markdownEntryTemplate),
        subPanelId = pick("subPanelId", subPanelId, comp.subPanelId),
        customCardId = pick("customCardId", customCardId, comp.customCardId),
        customCardPropsJson = pick("customCardPropsJson", customCardPropsJson, comp.customCardPropsJson),
        appLaunchMode = pick("appLaunchMode", appLaunchMode, comp.appLaunchMode),
        orientation = pick("orientation", orientation, comp.orientation),
        bgColorHex = pick("selectedBgColor", selectedBgColor, comp.bgColorHex),
        bgAlphaPercent = pick("bgAlphaPercent", bgAlphaPercent, comp.bgAlphaPercent),
        textColorHex = pick("selectedTextColor", selectedTextColor, comp.textColorHex),
        textAlphaPercent = pick("textAlphaPercent", textAlphaPercent, comp.textAlphaPercent)
    )

    fun revertOn(comp: ComponentItem): ComponentItem = comp.copy(
        x = pick("x", baseline.x, comp.x), y = pick("y", baseline.y, comp.y),
        w = pick("w", baseline.w, comp.w), h = pick("h", baseline.h, comp.h),
        cornerRadiusDp = pick("cornerRadius", baseline.cornerRadiusDp, comp.cornerRadiusDp),
        rotationDeg = pick("rotation", baseline.rotationDeg, comp.rotationDeg),
        showTitle = pick("showTitle", baseline.showTitle, comp.showTitle),
        containerCompact = pick("containerCompact", baseline.containerCompact, comp.containerCompact),
        containerColumns = pick("containerColumns", baseline.containerColumns, comp.containerColumns),
        containerLayout = pick("containerLayout", baseline.containerLayout, comp.containerLayout),
        containerPopupWidthDp = pick("popupWidth", baseline.containerPopupWidthDp, comp.containerPopupWidthDp),
        containerPopupHeightDp = pick("popupHeight", baseline.containerPopupHeightDp, comp.containerPopupHeightDp),
        containerItemSizeDp = pick("itemSize", baseline.containerItemSizeDp, comp.containerItemSizeDp),
        containerIconSizeDp = pick("iconSize", baseline.containerIconSizeDp, comp.containerIconSizeDp),
        containerItemGapDp = pick("itemGap", baseline.containerItemGapDp, comp.containerItemGapDp),
        containerRowGapDp = pick("rowGap", initialSavedRowGap, comp.containerRowGapDp),
        containerItemPaddingVerticalDp = pick(
            "itemPaddingVertical", baseline.containerItemPaddingVerticalDp, comp.containerItemPaddingVerticalDp
        ),
        containerIconLabelGapDp = pick("iconLabelGap", baseline.containerIconLabelGapDp, comp.containerIconLabelGapDp),
        gridSpanX = pick("gridSpanX", baseline.gridSpanX, comp.gridSpanX),
        gridSpanY = pick("gridSpanY", baseline.gridSpanY, comp.gridSpanY),
        paddingTopDp = pick("spacing_0", baseline.paddingTopDp, comp.paddingTopDp),
        paddingBottomDp = pick("spacing_1", baseline.paddingBottomDp, comp.paddingBottomDp),
        paddingLeftDp = pick("spacing_2", baseline.paddingLeftDp, comp.paddingLeftDp),
        paddingRightDp = pick("spacing_3", baseline.paddingRightDp, comp.paddingRightDp),
        marginTopDp = pick("spacing_4", baseline.marginTopDp, comp.marginTopDp),
        marginBottomDp = pick("spacing_5", baseline.marginBottomDp, comp.marginBottomDp),
        marginLeftDp = pick("spacing_6", baseline.marginLeftDp, comp.marginLeftDp),
        marginRightDp = pick("spacing_7", baseline.marginRightDp, comp.marginRightDp),
        autoHeight = pick("autoHeight", baseline.autoHeight, comp.autoHeight),
        title = pick("titleText", baseline.title, comp.title),
        iconUri = pick("iconUri", baseline.iconUri, comp.iconUri),
        textContent = pick("textContent", baseline.textContent, comp.textContent),
        intentUri = pick("intentUri", baseline.intentUri, comp.intentUri),
        markdownUri = pick("markdownUri", baseline.markdownUri, comp.markdownUri),
        markdownFileTemplate = pick(
            "markdownFileTemplate", baseline.markdownFileTemplate, comp.markdownFileTemplate
        ),
        markdownEntryTemplate = pick("markdownEntryTemplate", baseline.markdownEntryTemplate, comp.markdownEntryTemplate),
        subPanelId = pick("subPanelId", baseline.subPanelId, comp.subPanelId),
        customCardId = pick("customCardId", baseline.customCardId, comp.customCardId),
        customCardPropsJson = pick("customCardPropsJson", baseline.customCardPropsJson, comp.customCardPropsJson),
        appLaunchMode = pick("appLaunchMode", baseline.appLaunchMode, comp.appLaunchMode),
        orientation = pick("orientation", baseline.orientation, comp.orientation),
        bgColorHex = pick("selectedBgColor", baseline.bgColorHex, comp.bgColorHex),
        bgAlphaPercent = pick("bgAlphaPercent", baseline.bgAlphaPercent, comp.bgAlphaPercent),
        textColorHex = pick("selectedTextColor", baseline.textColorHex, comp.textColorHex),
        textAlphaPercent = pick("textAlphaPercent", baseline.textAlphaPercent, comp.textAlphaPercent),
        containerComponents = if (childrenLayoutMutated) baseline.containerComponents else comp.containerComponents,
        containerActions = if (childrenLayoutMutated) baseline.containerActions else comp.containerActions
    )
}

internal fun formatComponentSpacingSummary(spacing: List<Int>): String {
    if (spacing.size < 8) return "默认 0dp"
    val pad = spacing.take(4)
    val mar = spacing.drop(4).take(4)
    if (pad.all { it == 0 } && mar.all { it == 0 }) return "默认 0dp"
    val padStr = if (pad.distinct().size == 1) "${pad[0]}dp" else pad.joinToString("/")
    val marStr = if (mar.distinct().size == 1) "${mar[0]}dp" else mar.joinToString("/")
    return "内 $padStr · 外 $marStr"
}

internal enum class ComponentEditExternalExitDecision {
    PROCEED,
    REQUIRE_CONFIRM
}

/**
 * Flushes any pending debounced text draft before launching an external flow (picker / widget reconfigure).
 * Returns [ComponentEditExternalExitDecision.REQUIRE_CONFIRM] if a draft remains unapplied after flushing.
 */
internal fun decideComponentEditExternalExit(
    textDirty: Boolean,
    pendingDraft: Boolean,
    syncLive: () -> Boolean
): ComponentEditExternalExitDecision {
    val stillPending = if (textDirty) !syncLive() else pendingDraft
    return if (stillPending) ComponentEditExternalExitDecision.REQUIRE_CONFIRM
    else ComponentEditExternalExitDecision.PROCEED
}

/**
 * Resolves the live bound AppWidget ID strictly fail-closed: returns `null` if the component
 * was removed from [pageId] or has no valid live `widgetId > 0`, never falling back to a stale ID.
 */
internal fun resolveLiveWidgetIdForReconfigure(
    pages: List<com.example.globalminusone.data.PageConfig>,
    pageId: String,
    componentId: String
): Int? = pages.firstOrNull { it.id == pageId }
    ?.components
    ?.findComponent(componentId)
    ?.widgetId
    ?.takeIf { it > 0 }

internal fun resolveComponentEditTargetPageId(
    pages: List<com.example.globalminusone.data.PageConfig>,
    pageIndex: Int,
    componentId: String,
    lockedPageId: String? = null
): String {
    if (!lockedPageId.isNullOrBlank()) {
        return pages.firstOrNull { it.id == lockedPageId }
            ?.takeIf { it.components.findComponent(componentId) != null }
            ?.id
            .orEmpty()
    }
    return com.example.globalminusone.ui.panel.cards.resolveSourcePageId(pages, pageIndex, componentId)
        ?: pages.getOrNull(pageIndex)?.id.orEmpty()
}

internal fun formatComponentRotationSummary(rotationDeg: Int): String =
    if (rotationDeg == 0) "0° · 默认" else "${rotationDeg}°"

@Composable
fun ComponentEditModal(
    item: ComponentItem,
    pageIndex: Int,
    repository: MinusOneRepository,
    systemController: com.example.globalminusone.system.SystemController? = null,
    initialSection: String = "",
    lockedPageId: String? = null,
    onRegisterDismissHandler: (((() -> Unit)?) -> Unit)? = null,
    onDismiss: () -> Unit
) {
    val palette = LocalPanelPalette.current
    val colors = GmoTheme.colors
    val context = LocalContext.current
    val folderReturn = LocalFolderReturnState.current
    val panelActions = LocalPanelActions.current
    val liveSlice by repository.collectDistinctStateSlice(
        key = "component-edit-live",
        areEquivalent = PanelComponentEditSlice::hasSameInputs
    ) { it.toPanelComponentEditSlice() }
    val originalPageId = remember(repository, item.id, lockedPageId) {
        resolveComponentEditTargetPageId(
            pages = repository.state.value.pages,
            pageIndex = pageIndex,
            componentId = item.id,
            lockedPageId = lockedPageId
        )
    }
    if (!lockedPageId.isNullOrBlank() && originalPageId.isEmpty()) {
        val latestDismiss by rememberUpdatedState(onDismiss)
        LaunchedEffect(lockedPageId, item.id) {
            Toast.makeText(context, "目标页面或组件已不存在，已关闭属性设置", Toast.LENGTH_SHORT).show()
            latestDismiss()
        }
        return
    }
    val resolvedPageIndex = liveSlice.pages.indexOfFirst { it.id == originalPageId }
    val propertyTarget = remember(originalPageId, item.id) { PropertyCardTarget(originalPageId, item.id) }
    var pendingDraft by remember(repository, item.id) { mutableStateOf(false) }
    var textDirty by remember(item.id) { mutableStateOf(false) }
    var exitConfirmation by remember(repository, item.id) { mutableStateOf(false) }
    var pendingExitAction by remember(repository, item.id) { mutableStateOf<(() -> Unit)?>(null) }
    var confirmDelete by remember(item.id) { mutableStateOf(false) }
    var showSpacing by remember(item.id) { mutableStateOf(false) }
    var confirmResetKey by remember(item.id) { mutableStateOf("") }

    fun reportWriteResult(result: LayoutMutationResult) {
        if (result != LayoutMutationResult.APPLIED) {
            Toast.makeText(
                context,
                if (result == LayoutMutationResult.TARGET_CHANGED) "目标已变化或布局已锁定，请重新操作" else "更改未应用，输入已保留，请重试",
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    val liveChildren = liveSlice.pages.getOrNull(resolvedPageIndex)?.components.orEmpty()
    val liveItem = liveChildren.findComponent(item.id) ?: item
    val parentContainer = liveChildren.componentPath(item.id)?.dropLast(1)?.lastOrNull()
        ?.let { liveChildren.findComponent(it) }
    var section by remember(item.id, initialSection) { mutableStateOf(resolveInitialComponentEditTab(initialSection)) }
    val draft = remember(item.id) { ComponentEditDraft(item) }
    val hasChanges = draft.hasAnyChangesComparedToBaseline()
    val tokens = currentPanelOverlayTokens(palette)

    fun syncLive(): Boolean {
        val result = repository.tryUpdateComponent(originalPageId, item.id, draft::applyTo)
        val applied = result == LayoutMutationResult.APPLIED
        if (applied) textDirty = false
        pendingDraft = !applied
        reportWriteResult(result)
        return applied
    }
    val hasUnappliedDraft = pendingDraft && (textDirty || draft.applyTo(liveItem) != liveItem)
    fun flushBeforeExit(): Boolean = if (!textDirty && !hasUnappliedDraft) true else syncLive()
    fun requestClose() {
        if (textDirty) syncLive()
        if (pendingDraft && (textDirty || draft.applyTo(liveItem) != liveItem)) exitConfirmation = true else onDismiss()
    }
    val latestRequestClose by rememberUpdatedState(::requestClose)
    DisposableEffect(onRegisterDismissHandler) {
        onRegisterDismissHandler?.invoke { latestRequestClose() }
        onDispose { onRegisterDismissHandler?.invoke(null) }
    }
    PropertyModalBack {
        when {
            exitConfirmation -> Unit // Honors dismissOnBackPress = false; keep pendingExitAction intact until explicit choice
            confirmDelete -> confirmDelete = false
            else -> requestClose()
        }
    }
    LaunchedEffect(
        draft.titleText,
        draft.textContent,
        draft.intentUri,
        draft.markdownFileTemplate,
        draft.markdownEntryTemplate,
        textDirty
    ) {
        if (textDirty) {
            delay(220L)
            if (textDirty) syncLive()
        }
    }

    val applyOrientationChoice: (ComponentOrientation) -> Unit = { choice ->
        commitComponentLayoutEdit(draft, ::syncLive) {
            applyOrientationToDraft(item, this, liveSlice.pages.getOrNull(resolvedPageIndex), parentContainer, choice)
        }
    }
    val applyPresentationModeChoice: (LauncherCardPresentationMode) -> Unit = { mode ->
        commitComponentLayoutEdit(draft, ::syncLive) {
            val next = withCardPresentationMode(applyTo(liveItem), mode)
            w = next.w
            h = next.h
            gridSpanX = next.gridSpanX
            gridSpanY = next.gridSpanY
            autoHeight = next.autoHeight
            showTitle = next.showTitle
            intentUri = next.intentUri
            markdownUri = next.markdownUri
        }
    }
    fun runGuardedExternalExit(action: () -> Unit) {
        when (decideComponentEditExternalExit(textDirty, hasUnappliedDraft, ::syncLive)) {
            ComponentEditExternalExitDecision.REQUIRE_CONFIRM -> {
                pendingExitAction = action
                exitConfirmation = true
            }
            ComponentEditExternalExitDecision.PROCEED -> action()
        }
    }
    val requestComponentPicker: ((String) -> Unit) -> Unit = { launch ->
        runGuardedExternalExit {
            val latest = repository.state.value
            val page = latest.pages.firstOrNull { it.id == originalPageId }
            if (latest.advancedConfig.layoutLocked) {
                Toast.makeText(context, "布局已锁定，请先解锁", Toast.LENGTH_SHORT).show()
            } else if (page?.components?.findComponent(item.id) != null) {
                folderReturn?.clear(); onDismiss(); launch(page.id)
            }
        }
    }
    val launchReconfigure: (Int) -> Unit = { _ ->
        val latest = repository.state.value
        val widgetId = resolveLiveWidgetIdForReconfigure(
            pages = latest.pages,
            pageId = originalPageId,
            componentId = item.id
        )
        when {
            latest.advancedConfig.layoutLocked -> {
                Toast.makeText(context, "布局已锁定，请先解锁", Toast.LENGTH_SHORT).show()
            }
            widgetId == null -> {
                Toast.makeText(context, "该小部件已不存在或未绑定，无法重新配置", Toast.LENGTH_SHORT).show()
            }
            else -> {
                folderReturn?.clear(); onDismiss(); panelActions.closePanelForExternalApp?.invoke()
                if (context.activityEntryRequestsOrNull()?.openWidgetReconfigure(widgetId) != true) {
                    Toast.makeText(context, "无法打开小部件配置页面", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }
    val requestWidgetReconfigure: (Int) -> Unit = { widgetId ->
        runGuardedExternalExit { launchReconfigure(widgetId) }
    }
    val onInlinePropertyReset: (CardPropertyAction) -> Unit = { action ->
        if (flushBeforeExit()) {
            val result = executeCardPropertyAction(repository, propertyTarget, action)
            reportWriteResult(result)
            if (result == LayoutMutationResult.APPLIED) {
                confirmResetKey = ""
                onDismiss()
            }
        }
    }

    val modalTitle = draft.titleText.ifBlank { item.type.label }
    val modalSubtitle = if (draft.titleText.isNotBlank()) item.type.label else "卡片属性"

    InspectorSheetContainer(
        config = InspectorSheetConfig(
            title = modalTitle,
            subtitle = modalSubtitle,
            peekLabel = "正在预览画布 · 点击恢复编辑",
            showPeekToggle = true,
            compactFit = true
        ),
        accent = tokens.accent,
        tokens = tokens,
        onDismiss = ::requestClose
    ) {
        val onShowHint = LocalInspectorHintHandler.current
        Column(modifier = Modifier.weight(1f, fill = false)) {
            ComponentEditQuickTabs(
                itemType = item.type,
                section = section,
                colors = colors,
                onShowHint = onShowHint,
                onSelectSection = { confirmResetKey = ""; confirmDelete = false; section = it },
                onArmDelete = { confirmDelete = !confirmDelete }
            )
            Spacer(modifier = Modifier.height(10.dp))
            Column(
                modifier = Modifier
                    .weight(1f, fill = false)
                    .verticalScroll(key(section) { rememberScrollState() }),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                ComponentEditTabBody(
                    section = section,
                    item = item,
                    liveItem = liveItem,
                    draft = draft,
                    liveSlice = liveSlice,
                    originalPageId = originalPageId,
                    resolvedPageIndex = resolvedPageIndex,
                    liveChildren = liveChildren,
                    parentContainer = parentContainer,
                    pendingDraft = hasUnappliedDraft,
                    showSpacing = showSpacing,
                    confirmResetKey = confirmResetKey,
                    repository = repository,
                    systemController = systemController,
                    palette = palette,
                    colors = colors,
                    onShowHint = onShowHint,
                    onToggleSpacing = { showSpacing = !showSpacing },
                    onArmResetKey = { confirmResetKey = it },
                    onInlinePropertyReset = onInlinePropertyReset,
                    onSelectPresentationMode = applyPresentationModeChoice,
                    onSelectOrientation = applyOrientationChoice,
                    onSyncLive = ::syncLive,
                    onFlushBeforeCompact = ::flushBeforeExit,
                    onTextEdit = { textDirty = true },
                    onRestoreIcon = if (draft.iconUri.isNotBlank() || liveItem.iconUri.isNotBlank()) {
                        { commitComponentLayoutEdit(draft, ::syncLive) { iconUri = "" }; Unit }
                    } else null,
                    onPickIcon = { requestComponentPicker { pageId -> PanelFileBrowser.requestComponentIcon(context, pageId, item.id) } },
                    onPickFileOrImage = { isImage ->
                        requestComponentPicker { pageId ->
                            if (isImage) PanelFileBrowser.requestImage(context, pageId, item.id)
                            else PanelFileBrowser.requestFile(context, pageId, item.id)
                        }
                    },
                    onChildrenCompacted = { draft.childrenLayoutMutated = true },
                    onRequestWidgetReconfigure = requestWidgetReconfigure
                )
            }
            if (hasUnappliedDraft) {
                Spacer(modifier = Modifier.height(6.dp))
                Text("更改尚未应用，输入已保留。", color = colors.destructive, fontSize = 11.5.sp)
            }
            Spacer(modifier = Modifier.height(10.dp))
            ComponentEditBottomBar(
                isContainer = item.type in setOf(ComponentType.CONTAINER_BOX, ComponentType.FOLDER),
                confirmDelete = confirmDelete,
                hasChanges = hasChanges,
                pendingDraft = pendingDraft,
                colors = colors,
                onShowHint = onShowHint,
                onCancelDelete = { confirmDelete = false },
                onConfirmDelete = {
                    if (flushBeforeExit()) {
                        val result = executeCardPropertyAction(repository, propertyTarget, CardPropertyAction.DELETE)
                        reportWriteResult(result)
                        if (result == LayoutMutationResult.APPLIED) {
                            confirmDelete = false
                            onDismiss()
                        }
                    }
                },
                onRevert = {
                    val res = repository.tryUpdateComponent(originalPageId, item.id, draft::revertOn)
                    reportWriteResult(res)
                    if (res == LayoutMutationResult.APPLIED) {
                        textDirty = false
                        onDismiss()
                    }
                },
                onDone = { if (flushBeforeExit()) onDismiss() }
            )
        }
    }

    if (exitConfirmation) {
        val finishExit: () -> Unit = {
            val next = pendingExitAction
            pendingExitAction = null
            exitConfirmation = false
            next?.invoke() ?: onDismiss()
        }
        PanelAlertDialog(
            onDismissRequest = { pendingExitAction = null; exitConfirmation = false },
            dismissOnClickOutside = false,
            dismissOnBackPress = false,
            title = { Text("仍有未应用的更改") },
            text = { Text("输入已保留。可以重试保存，或放弃尚未应用的输入。此前已应用的更改会保留。") },
            confirmButton = { TextButton(onClick = { if (syncLive()) finishExit() }) { Text("重试并继续") } },
            dismissButton = { TextButton(onClick = finishExit) { Text("放弃未应用输入") } }
        )
    }
}

private fun applyOrientationToDraft(
    item: ComponentItem,
    draft: ComponentEditDraft,
    activePage: com.example.globalminusone.data.PageConfig?,
    parentContainer: ComponentItem?,
    choice: ComponentOrientation
) {
    val inGrid = (parentContainer == null && activePage?.layoutType == PageLayoutType.GRID) ||
        parentContainer?.containerLayout == ContainerLayoutType.GRID
    draft.orientation = choice
    when (choice) {
        ComponentOrientation.VERTICAL -> applyVerticalOrientationToDraft(item, draft, inGrid)
        ComponentOrientation.HORIZONTAL -> applyHorizontalOrientationToDraft(item, draft, inGrid)
        ComponentOrientation.AUTO -> Unit
    }
}

private fun applyVerticalOrientationToDraft(
    item: ComponentItem,
    draft: ComponentEditDraft,
    inGrid: Boolean
) {
    if (inGrid) {
        val defSpan = defaultGridSpanForOrientation(item.type, ComponentOrientation.VERTICAL) ?: return
        if (draft.gridSpanX == 0 || draft.gridSpanY == 0 || draft.gridSpanX > draft.gridSpanY) {
            draft.gridSpanX = defSpan.first
            draft.gridSpanY = defSpan.second
            draft.autoHeight = false
        }
        return
    }
    if (draft.w > draft.h || draft.h <= item.type.defaultH) {
        draft.w = minOf(draft.w, 8).coerceAtLeast(5)
        draft.h = maxOf(draft.h, if (isSliderBarType(item.type)) 16 else 14)
        draft.autoHeight = false
    }
}

private fun applyHorizontalOrientationToDraft(
    item: ComponentItem,
    draft: ComponentEditDraft,
    inGrid: Boolean
) {
    if (inGrid) {
        if (draft.gridSpanX == 1 && draft.gridSpanY >= 2) {
            draft.gridSpanX = 0
            draft.gridSpanY = 0
        }
    } else if (draft.h > draft.w) {
        draft.w = item.type.defaultW.coerceAtLeast(12)
        draft.h = item.type.defaultH
    }
}

@Composable
private fun ComponentEditTabBody(
    section: String,
    item: ComponentItem,
    liveItem: ComponentItem,
    draft: ComponentEditDraft,
    liveSlice: PanelComponentEditSlice,
    originalPageId: String,
    resolvedPageIndex: Int,
    liveChildren: List<ComponentItem>,
    parentContainer: ComponentItem?,
    pendingDraft: Boolean,
    showSpacing: Boolean,
    confirmResetKey: String,
    repository: MinusOneRepository,
    systemController: com.example.globalminusone.system.SystemController?,
    palette: PanelPalette,
    colors: GmoColors,
    onShowHint: ((String) -> Unit)?,
    onToggleSpacing: () -> Unit,
    onArmResetKey: (String) -> Unit,
    onInlinePropertyReset: (CardPropertyAction) -> Unit,
    onSelectPresentationMode: (LauncherCardPresentationMode) -> Unit,
    onSelectOrientation: (ComponentOrientation) -> Unit,
    onSyncLive: () -> Boolean,
    onFlushBeforeCompact: () -> Boolean,
    onTextEdit: () -> Unit,
    onRestoreIcon: (() -> Unit)?,
    onPickIcon: () -> Unit,
    onPickFileOrImage: (Boolean) -> Unit,
    onChildrenCompacted: () -> Unit,
    onRequestWidgetReconfigure: (Int) -> Unit
) {
    when (section) {
        "内容" -> {
            ComponentEditQuickFormatBlock(
                item = item,
                draft = draft,
                onSelectPresentationMode = onSelectPresentationMode,
                onSelectOrientation = onSelectOrientation
            )
            ComponentEditContentSection(
                item = item,
                draft = draft,
                originalPageId = originalPageId,
                pendingDraft = pendingDraft,
                repository = repository,
                syncLive = onSyncLive,
                onTextEdit = onTextEdit,
                onPickIcon = onPickIcon,
                onRestoreIcon = onRestoreIcon,
                onPickFileOrImage = onPickFileOrImage
            )
            WidgetReconfigureRow(
                item = liveItem,
                onRequestReconfigure = onRequestWidgetReconfigure
            )
        }
        "位置与尺寸" -> {
            ComponentEditGeometrySection(
                item = item,
                draft = draft,
                liveSlice = liveSlice,
                resolvedPageIndex = resolvedPageIndex,
                parentContainer = parentContainer,
                repository = repository,
                syncLive = onSyncLive
            )
            GmoCollapsibleSummaryCard(
                title = "内外边距",
                summary = formatComponentSpacingSummary(draft.spacing),
                expanded = showSpacing,
                onToggleExpanded = onToggleSpacing,
                hint = "展开微调卡片四向内边距与外边距 (dp)",
                onShowHint = onShowHint,
                colors = colors
            ) {
                Text("内边距 (dp)", style = GmoTypography.hint, color = colors.textSecondary, fontWeight = FontWeight.SemiBold)
                PropertySpacingFields(draft.spacing.take(4)) { index, value ->
                    commitComponentLayoutEdit(draft, onSyncLive) {
                        spacing = spacing.toMutableList().also { it[index] = value }
                    }
                }
                GmoHairlineDivider(colors = colors)
                Text("外边距 (dp)", style = GmoTypography.hint, color = colors.textSecondary, fontWeight = FontWeight.SemiBold)
                PropertySpacingFields(draft.spacing.drop(4)) { index, value ->
                    commitComponentLayoutEdit(draft, onSyncLive) {
                        spacing = spacing.toMutableList().also { it[index + 4] = value }
                    }
                }
            }
            InlineTwoTapResetPill(
                idleLabel = "恢复默认大小",
                confirmLabel = "再次点击确认恢复默认大小",
                armed = confirmResetKey == "size",
                colors = colors
            ) {
                if (confirmResetKey == "size") onInlinePropertyReset(CardPropertyAction.RESTORE_SIZE)
                else onArmResetKey("size")
            }
        }
        "外观" -> {
            ComponentEditAppearanceSection(
                draft = draft,
                palette = palette,
                syncLive = onSyncLive
            )
            InlineTwoTapResetPill(
                idleLabel = "恢复默认外观",
                confirmLabel = "再次点击确认恢复默认外观",
                armed = confirmResetKey == "style",
                colors = colors
            ) {
                if (confirmResetKey == "style") onInlinePropertyReset(CardPropertyAction.RESET_STYLE)
                else onArmResetKey("style")
            }
        }
        "无线控制方式" -> {
            if (systemController != null) {
                RadioControlSettings(systemController)
            } else {
                GmoSectionCard {
                    Text("无线控制器暂不可用，请重新打开卡片属性。", color = colors.textSecondary, fontSize = 12.sp)
                }
            }
        }
        "容器与行为", "内部排列", "内部尺寸与间距", "图标与文字留白", "文件夹窗口" -> {
            ComponentEditContainerSection(
                item = item,
                draft = draft,
                liveSlice = liveSlice,
                resolvedPageIndex = resolvedPageIndex,
                liveChildren = liveChildren,
                repository = repository,
                syncLive = onSyncLive,
                flushBeforeCompact = onFlushBeforeCompact,
                onChildrenCompacted = onChildrenCompacted
            )
        }
    }
}

@NonRestartableComposable
@Composable
private fun ComponentEditQuickTabs(
    itemType: ComponentType,
    section: String,
    colors: GmoColors,
    onShowHint: ((String) -> Unit)?,
    onSelectSection: (String) -> Unit,
    onArmDelete: () -> Unit
) {
    val containerActive = section in setOf("容器与行为", "内部排列", "内部尺寸与间距", "图标与文字留白", "文件夹窗口")
    val quickTabs = buildList {
        add(Triple("基础", "内容", "编辑名称、图标、内容与目标动作"))
        add(Triple("尺寸", "位置与尺寸", "调整占格、坐标宽高与内外边距"))
        add(Triple("外观", "外观", "调节单卡底色、不透明度、文字色、圆角与旋转"))
        if (itemType in setOf(ComponentType.SWITCH_WIFI, ComponentType.SWITCH_BLUETOOTH)) {
            add(Triple("控制", "无线控制方式", "切换 Wi-Fi 或蓝牙的底层执行通道"))
        }
        if (itemType in setOf(ComponentType.CONTAINER_BOX, ComponentType.FOLDER)) {
            add(Triple("容器", "内部排列", "调整容器网格排列、间距与弹窗尺寸"))
        }
    }
    val selectedIndex = quickTabs.indexOfFirst { (_, target, _) ->
        if (target == "内部排列") containerActive else section == target
    }.coerceAtLeast(0)
    val deleteMod = if (onShowHint != null) {
        Modifier.clickableWithHint(
            hint = "删除当前卡片（底部将出现二次确认）",
            onShowHint = onShowHint,
            onClick = onArmDelete
        )
    } else {
        Modifier.clickable(onClick = onArmDelete)
    }

    Row(
        modifier = Modifier.fillMaxWidth().gmoDragPeekChromeFade(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        GmoUnderlineTabBar(
            tabs = quickTabs.map { GmoTabItem(it.first, it.third) },
            selectedIndex = selectedIndex,
            onSelect = { idx -> onSelectSection(quickTabs[idx].second) },
            scrollable = quickTabs.size > 4,
            onShowHint = onShowHint,
            colors = colors,
            modifier = Modifier.weight(1f)
        )
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(32.dp)
                .clip(RoundedCornerShape(GmoMetricsDp.WELL_RADIUS.dp))
                .background(colors.destructiveSoft)
                .then(deleteMod)
        ) {
            Icon(
                imageVector = Icons.Rounded.DeleteOutline,
                contentDescription = "删除卡片",
                tint = colors.destructive,
                modifier = Modifier.size(16.dp)
            )
        }
    }
}

@NonRestartableComposable
@Composable
private fun ComponentEditQuickFormatBlock(
    item: ComponentItem,
    draft: ComponentEditDraft,
    onSelectPresentationMode: (LauncherCardPresentationMode) -> Unit,
    onSelectOrientation: (ComponentOrientation) -> Unit
) {
    val presentationMode = remember(item.type, draft.intentUri, draft.gridSpanX, draft.gridSpanY, draft.w, draft.h) {
        parseCardPresentationMode(draft.applyTo(item))
    }
    if (presentationMode != null) {
        PropertySectionCard(title = "展现方式") {
            PresentationModeSelectorRow(selected = presentationMode, onSelect = onSelectPresentationMode)
        }
    }
    if (supportsVerticalOrientation(item.type)) {
        PropertySectionCard(title = "排布方向") {
            OrientationSelectorRow(selected = draft.orientation, onSelect = onSelectOrientation)
        }
    }
}

@NonRestartableComposable
@Composable
private fun ComponentEditBottomBar(
    isContainer: Boolean,
    confirmDelete: Boolean,
    hasChanges: Boolean,
    pendingDraft: Boolean,
    colors: GmoColors,
    onShowHint: ((String) -> Unit)?,
    onCancelDelete: () -> Unit,
    onConfirmDelete: () -> Unit,
    onRevert: () -> Unit,
    onDone: () -> Unit
) {
    if (confirmDelete) {
        Column(modifier = Modifier.fillMaxWidth().gmoDragPeekChromeFade()) {
            GmoHairlineDivider(colors = colors)
            Spacer(Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (isContainer) "删除容器及全部子卡？" else "删除此卡片？",
                    color = colors.destructive,
                    style = GmoTypography.rowLabel,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .heightIn(min = 38.dp)
                        .clip(RoundedCornerShape(GmoMetricsDp.WELL_RADIUS.dp))
                        .background(colors.surfaceControl)
                        .clickable(onClick = onCancelDelete)
                        .padding(horizontal = 14.dp, vertical = 8.dp)
                ) {
                    Text("取消", color = colors.textPrimary, style = GmoTypography.rowLabel)
                }
                GmoDestructivePill(
                    label = "确认删除",
                    onClick = onConfirmDelete,
                    colors = colors
                )
            }
        }
    } else {
        GmoFooterBar(
            primaryLabel = if (pendingDraft) "重试并完成" else "完成",
            onPrimaryClick = onDone,
            secondaryLabel = if (hasChanges) "还原改动" else null,
            onSecondaryClick = if (hasChanges) onRevert else null,
            secondaryHint = "撤销本次弹窗中的所有属性修改并关闭",
            onShowHint = onShowHint,
            colors = colors
        )
    }
}

@NonRestartableComposable
@Composable
private fun InlineTwoTapResetPill(
    idleLabel: String,
    confirmLabel: String,
    armed: Boolean,
    colors: GmoColors,
    onClick: () -> Unit
) {
    if (armed) {
        GmoDestructivePill(
            label = confirmLabel,
            onClick = onClick,
            modifier = Modifier.fillMaxWidth(),
            colors = colors
        )
    } else {
        val shape = RoundedCornerShape(GmoMetricsDp.WELL_RADIUS.dp)
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .fillMaxWidth()
                .gmoDragPeekChromeFade()
                .heightIn(min = 38.dp)
                .clip(shape)
                .background(colors.surfaceControl)
                .clickable(onClick = onClick)
                .padding(horizontal = 12.dp, vertical = 8.dp)
        ) {
            Text(
                text = idleLabel,
                color = colors.textSecondary,
                style = GmoTypography.rowLabel,
                fontWeight = FontWeight.Medium
            )
        }
    }
}

internal fun resolveInitialComponentEditTab(initialSection: String): String = when (initialSection) {
    "", "内容", "重置与删除" -> "内容"
    "间距" -> "位置与尺寸"
    else -> initialSection
}

/** Restore the service modal handler when the property menu leaves composition. */
@Composable
internal fun PropertyModalBack(onBack: () -> Unit) {
    val latestBack by rememberUpdatedState(onBack)
    val host = LocalPanelModalHostOrNull.current
    PanelBackEffect(
        priority = OverlayBackRegistry.PRIORITY_PROPERTY_MODAL,
        ownerKeyPrefix = "panel.property_modal"
    ) {
        if (host?.dismiss() != true) latestBack()
        true
    }
}

@Composable
internal fun PropertySectionCard(title: String? = null, content: @Composable ColumnScope.() -> Unit) {
    if (!title.isNullOrBlank()) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            GmoSectionCaption(title = title)
            GmoSectionCard(content = content)
        }
    } else {
        GmoSectionCard(content = content)
    }
}

@Composable
private fun WidgetReconfigureRow(
    item: ComponentItem,
    onRequestReconfigure: (Int) -> Unit
) {
    if (item.type != ComponentType.APP_WIDGET || item.widgetId <= 0) return
    val context = LocalContext.current
    val colors = GmoTheme.colors
    val canReconfigure by produceState(false, context, item.widgetId) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val info = runCatching {
                android.appwidget.AppWidgetManager.getInstance(context).getAppWidgetInfo(item.widgetId)
            }.getOrNull()
            WidgetBindingPolicy.canReconfigureWidget(item.widgetId, info?.configure != null)
        }
    }
    if (!canReconfigure) return
    val shape = RoundedCornerShape(GmoMetricsDp.WELL_RADIUS.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .gmoDragPeekChromeFade()
            .heightIn(min = 42.dp)
            .clip(shape)
            .background(colors.surfaceCard)
            .clickable { onRequestReconfigure(item.widgetId) }
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text("重新配置小部件…", style = GmoTypography.rowLabel, color = colors.textPrimary, fontWeight = FontWeight.SemiBold)
        Icon(Icons.Rounded.KeyboardArrowRight, contentDescription = null, tint = colors.textSecondary, modifier = Modifier.size(16.dp))
    }
}

@Composable
internal fun PropertySpacingFields(values: List<Int>, onChange: (Int, Int) -> Unit) {
    listOf("上", "下", "左", "右").chunked(2).forEachIndexed { row, labels ->
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            labels.forEachIndexed { column, label ->
                val index = row * 2 + column
                NumberStepper(label, values[index], { onChange(index, it) }, minimum = 0, maximum = 64, modifier = Modifier.weight(1f))
            }
        }
    }
}

@Composable
internal fun PropertySwitch(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    GmoSectionCard(contentPadding = PaddingValues(horizontal = GmoMetricsDp.CARD_PADDING.dp, vertical = 5.dp)) {
        InlinePropertySwitchRow(label = label, checked = checked, onChange = onChange)
    }
}

@Composable
internal fun InlinePropertySwitchRow(
    label: String,
    checked: Boolean,
    enabled: Boolean = true,
    hint: String? = null,
    onChange: (Boolean) -> Unit
) {
    val colors = GmoTheme.colors
    val onShowHint = LocalInspectorHintHandler.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            text = label,
            modifier = Modifier.weight(1f).gmoDragPeekChromeFade(),
            color = if (enabled) colors.textPrimary else colors.textMuted,
            style = GmoTypography.rowLabel,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
        GmoCompactSwitch(
            checked = checked,
            onCheckedChange = onChange,
            enabled = enabled,
            hint = hint,
            onShowHint = onShowHint,
            colors = colors
        )
    }
}

/** A direct settings entry owns a boundary, not the invisible parents of the property tree. */
internal fun previousPropertySection(section: String, entrySection: String): String? = when {
    section == entrySection || section.isEmpty() -> null
    section in setOf("内部排列", "内部尺寸与间距", "图标与文字留白", "文件夹窗口") -> "容器与行为"
    else -> ""
}
