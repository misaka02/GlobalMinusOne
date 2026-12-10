package com.example.globalminusone.ui.panel.editor

import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.globalminusone.WidgetBindingPolicy
import com.example.globalminusone.WidgetPickerActivity
import com.example.globalminusone.data.*
import com.example.globalminusone.data.state.toPanelRenderSnapshot
import com.example.globalminusone.system.file.PanelFileBrowser
import com.example.globalminusone.ui.AppIcons as Icons
import com.example.globalminusone.ui.collectStateSlice
import com.example.globalminusone.data.ComponentItem
import com.example.globalminusone.data.ComponentOrientation
import com.example.globalminusone.data.ComponentType
import com.example.globalminusone.data.ContainerLayoutType
import com.example.globalminusone.data.policy.LauncherCardPresentationMode
import com.example.globalminusone.data.LayoutMutationResult
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.PageLayoutType
import com.example.globalminusone.data.operations.componentPath
import com.example.globalminusone.data.policy.containerIconSizeDp
import com.example.globalminusone.data.policy.containerPopupHeightDp
import com.example.globalminusone.data.policy.containerPopupWidthDp
import com.example.globalminusone.data.policy.containerRowGapDp
import com.example.globalminusone.data.policy.defaultGridSpanForOrientation
import com.example.globalminusone.data.operations.findComponent
import com.example.globalminusone.data.policy.isSliderBarType
import com.example.globalminusone.data.policy.parseCardPresentationMode
import com.example.globalminusone.data.policy.supportsVerticalOrientation
import com.example.globalminusone.data.policy.withCardPresentationMode
import com.example.globalminusone.ui.panel.container.LocalFolderReturnState
import com.example.globalminusone.ui.panel.LocalPanelActions
import com.example.globalminusone.ui.panel.LocalPanelModalHost
import com.example.globalminusone.ui.panel.LocalPanelPalette
import com.example.globalminusone.ui.panel.PanelAlertDialog
import com.example.globalminusone.ui.panel.PanelModalBackHandler
import com.example.globalminusone.ui.panel.PanelPalette
import com.example.globalminusone.ui.panel.panelOverlayTokens
import com.example.globalminusone.ui.panel.cards.RadioControlSettings
import com.example.globalminusone.ui.panel.shell.InspectorSheetConfig
import com.example.globalminusone.ui.panel.shell.InspectorSheetContainer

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
        title = pick("titleText", titleText, comp.title), textContent = pick("textContent", textContent, comp.textContent),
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
        textAlphaPercent = pick("textAlphaPercent", baseline.textAlphaPercent, comp.textAlphaPercent)
    )
}


@Composable
fun ComponentEditModal(
    item: ComponentItem,
    pageIndex: Int,
    repository: MinusOneRepository,
    systemController: com.example.globalminusone.system.SystemController? = null,
    initialSection: String = "",
    onDismiss: () -> Unit
) {
    val palette = LocalPanelPalette.current
    val context = LocalContext.current
    val folderReturn = LocalFolderReturnState.current
    val panelActions = LocalPanelActions.current
    val liveState by repository.collectStateSlice { it.toPanelRenderSnapshot() }
    val originalPageId = remember(repository, item.id) { repository.state.value.pages.getOrNull(pageIndex)?.id.orEmpty() }
    val resolvedPageIndex = liveState.pages.indexOfFirst { it.id == originalPageId }
    val propertyTarget = remember(originalPageId, item.id) { PropertyCardTarget(originalPageId, item.id) }
    var pendingDraft by remember(repository, item.id) { mutableStateOf(false) }
    var exitConfirmation by remember(repository, item.id) { mutableStateOf(false) }
    var pendingExitAction by remember(repository, item.id) { mutableStateOf<(() -> Unit)?>(null) }
    var confirmDelete by remember(item.id) { mutableStateOf(false) }
    val initialHasSpacing = remember(item.id) {
        listOf(
            item.paddingTopDp, item.paddingBottomDp, item.paddingLeftDp, item.paddingRightDp,
            item.marginTopDp, item.marginBottomDp, item.marginLeftDp, item.marginRightDp
        ).any { it != 0 }
    }
    var showSpacing by remember(item.id) { mutableStateOf(initialHasSpacing) }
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
    fun requestClose() { if (pendingDraft) exitConfirmation = true else onDismiss() }

    val liveChildren = liveState.pages.getOrNull(resolvedPageIndex)?.components.orEmpty()
    val liveItem = liveChildren.findComponent(item.id) ?: item
    val parentContainer = liveChildren.componentPath(item.id)?.dropLast(1)?.lastOrNull()
        ?.let { liveChildren.findComponent(it) }
    var section by remember(item.id, initialSection) { mutableStateOf(resolveInitialComponentEditTab(initialSection)) }
    val initialSnapshot = remember(item.id) { item }
    val draft = remember(item.id) { ComponentEditDraft(item) }
    val hasChanges = draft.applyTo(initialSnapshot) != initialSnapshot

    PropertyModalBack {
        if (exitConfirmation) exitConfirmation = false
        else if (confirmDelete) confirmDelete = false
        else requestClose()
    }

    val tokens = panelOverlayTokens(palette)
    val modalBg = tokens.elevatedSurface
    val modalTextPrimary = tokens.textPrimary
    val modalTextSecondary = tokens.textSecondary
    val modalTrack = tokens.chipBg
    val modalBorder = tokens.border

    fun syncLive(): Boolean {
        val result = repository.tryUpdateComponent(originalPageId, item.id, draft::applyTo)
        pendingDraft = result != LayoutMutationResult.APPLIED
        reportWriteResult(result)
        return !pendingDraft
    }

    fun applyOrientationChoice(choice: ComponentOrientation) {
        val activePage = liveState.pages.getOrNull(resolvedPageIndex)
        val inGridPage = parentContainer == null && activePage?.layoutType == PageLayoutType.GRID
        val inGridContainer = parentContainer?.containerLayout == ContainerLayoutType.GRID
        draft.orientation = choice
        if (choice == ComponentOrientation.VERTICAL) {
            if (inGridPage || inGridContainer) {
                val defSpan = defaultGridSpanForOrientation(item.type, choice)
                if (defSpan != null && (draft.gridSpanX == 0 || draft.gridSpanY == 0 || draft.gridSpanX > draft.gridSpanY)) {
                    draft.gridSpanX = defSpan.first
                    draft.gridSpanY = defSpan.second
                    draft.autoHeight = false
                }
            } else if (draft.w > draft.h || draft.h <= item.type.defaultH) {
                draft.w = minOf(draft.w, 8).coerceAtLeast(5)
                draft.h = maxOf(draft.h, if (isSliderBarType(item.type)) 16 else 14)
                draft.autoHeight = false
            }
        } else if (choice == ComponentOrientation.HORIZONTAL) {
            if (inGridPage || inGridContainer) {
                if (draft.gridSpanX == 1 && draft.gridSpanY >= 2) {
                    draft.gridSpanX = 0
                    draft.gridSpanY = 0
                }
            } else if (draft.h > draft.w) {
                draft.w = item.type.defaultW.coerceAtLeast(12)
                draft.h = item.type.defaultH
            }
        }
        syncLive()
    }

    fun applyPresentationModeChoice(mode: LauncherCardPresentationMode) {
        val liveItem = liveChildren.findComponent(item.id) ?: item
        val next = withCardPresentationMode(draft.applyTo(liveItem), mode)
        draft.w = next.w
        draft.h = next.h
        draft.gridSpanX = next.gridSpanX
        draft.gridSpanY = next.gridSpanY
        draft.autoHeight = next.autoHeight
        draft.showTitle = next.showTitle
        draft.intentUri = next.intentUri
        draft.markdownUri = next.markdownUri
        syncLive()
    }

    val modalTitle = draft.titleText.ifBlank { item.type.label }
    val modalSubtitle = if (draft.titleText.isNotBlank()) "卡片属性 · ${item.type.label}" else "卡片属性"
    val onInlinePropertyReset: (CardPropertyAction) -> Unit = { action ->
        if (!pendingDraft || syncLive()) {
            val result = executeCardPropertyAction(repository, propertyTarget, action)
            reportWriteResult(result)
            if (result == LayoutMutationResult.APPLIED) {
                confirmResetKey = ""
                onDismiss()
            }
        }
    }

    InspectorSheetContainer(
        config = InspectorSheetConfig(modalTitle, modalSubtitle, peekLabel = "正在预览画布 · 点击恢复编辑", showPeekToggle = true),
        accent = palette.accent, tokens = tokens, onDismiss = ::requestClose
    ) {
        Column(modifier = Modifier.weight(1f, fill = false)) {
                ComponentEditQuickTabs(item.type, section, palette.accent, modalTrack, modalTextSecondary) {
                    confirmResetKey = ""; section = it
                }
                Spacer(modifier = Modifier.height(10.dp))
                Column(
                    modifier = Modifier.weight(1f, fill = false).verticalScroll(key(section) { rememberScrollState() }),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    when (section) {
                        "内容" -> {
                            ComponentEditQuickFormatBlock(
                                item, draft, palette.accent, modalTrack, modalTextPrimary,
                                ::applyPresentationModeChoice, ::applyOrientationChoice
                            )
                            val restoreIconAction: (() -> Unit)? = if (liveItem.iconUri.isNotBlank()) {
                                { reportWriteResult(repository.tryUpdateComponent(originalPageId, item.id) { it.copy(iconUri = "") }) }
                            } else null
                            fun requestComponentPicker(launch: (String) -> Unit) {
                                val open = {
                                    val latest = repository.state.value
                                    val page = latest.pages.firstOrNull { it.id == originalPageId }
                                    if (latest.advancedConfig.layoutLocked) {
                                        Toast.makeText(context, "布局已锁定，请先解锁", Toast.LENGTH_SHORT).show()
                                    } else if (page?.components?.findComponent(item.id) != null) {
                                        folderReturn?.clear(); onDismiss(); launch(page.id)
                                    }
                                }
                                if (pendingDraft) { pendingExitAction = open; exitConfirmation = true } else open()
                            }
                            ComponentEditContentSection(
                                item, draft, originalPageId, pendingDraft, repository, palette, modalTrack,
                                modalTextPrimary, modalTextSecondary, ::syncLive,
                                onPickIcon = {
                                    requestComponentPicker { pageId -> PanelFileBrowser.requestComponentIcon(context, pageId, item.id) }
                                },
                                onRestoreIcon = restoreIconAction
                            ) { isImage ->
                                requestComponentPicker { pageId ->
                                    if (isImage) PanelFileBrowser.requestImage(context, pageId, item.id)
                                    else PanelFileBrowser.requestFile(context, pageId, item.id)
                                }
                            }
                            fun launchReconfigure(widgetId: Int) {
                                folderReturn?.clear(); onDismiss(); panelActions.closePanelForExternalApp?.invoke()
                                runCatching { context.startActivity(WidgetPickerActivity.createReconfigureIntent(context, widgetId)) }
                                    .onFailure { Toast.makeText(context, "无法打开小部件配置页面", Toast.LENGTH_SHORT).show() }
                            }
                            WidgetReconfigureRow(item, pendingDraft, {
                                pendingExitAction = { launchReconfigure(item.widgetId) }; exitConfirmation = true
                            }, ::launchReconfigure)
                        }
                        "位置与尺寸" -> {
                            ComponentEditGeometrySection(
                                item, draft, liveState, resolvedPageIndex, originalPageId, parentContainer, pendingDraft,
                                repository, palette, modalTrack, modalTextPrimary, modalTextSecondary, ::syncLive,
                                ::reportWriteResult, ::requestClose
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(modalTrack)
                                    .clickable { showSpacing = !showSpacing }.padding(horizontal = 12.dp, vertical = 9.dp),
                                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text("内边距与外边距（高级）", color = modalTextPrimary, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                                Icon(
                                    if (showSpacing) Icons.Rounded.KeyboardArrowUp else Icons.Rounded.KeyboardArrowDown,
                                    contentDescription = null, tint = modalTextSecondary, modifier = Modifier.size(16.dp)
                                )
                            }
                            if (showSpacing) {
                                PropertySectionCard(title = "内边距 (dp)") {
                                    PropertySpacingFields(draft.spacing.take(4)) { index, value ->
                                        draft.spacing = draft.spacing.toMutableList().also { it[index] = value }; syncLive()
                                    }
                                }
                                PropertySectionCard(title = "外边距 (dp)") {
                                    PropertySpacingFields(draft.spacing.drop(4)) { index, value ->
                                        draft.spacing = draft.spacing.toMutableList().also { it[index + 4] = value }; syncLive()
                                    }
                                }
                            }
                            InlineTwoTapResetPill(
                                "恢复默认大小", "再次点击确认恢复默认大小", confirmResetKey == "size", tokens
                            ) {
                                if (confirmResetKey == "size") onInlinePropertyReset(CardPropertyAction.RESTORE_SIZE)
                                else confirmResetKey = "size"
                            }
                        }
                        "外观" -> {
                            ComponentEditAppearanceSection(draft, palette, modalTrack, modalTextPrimary, ::syncLive)
                            InlineTwoTapResetPill(
                                "恢复默认外观", "再次点击确认恢复默认外观", confirmResetKey == "style", tokens
                            ) {
                                if (confirmResetKey == "style") onInlinePropertyReset(CardPropertyAction.RESET_STYLE)
                                else confirmResetKey = "style"
                            }
                        }
                        "无线控制方式" -> {
                            if (systemController != null) RadioControlSettings(systemController)
                            else Text("无线控制器暂不可用，请重新打开卡片属性。", color = modalTextSecondary, fontSize = 12.sp)
                        }
                        "容器与行为", "内部排列", "内部尺寸与间距", "图标与文字留白", "文件夹窗口" -> {
                            ContainerSubSectionTabs(item.type, section, palette.accent, modalTrack, modalTextSecondary) { section = it }
                            ComponentEditContainerSection(
                                section, item, draft, liveState, resolvedPageIndex, liveChildren, repository, palette,
                                modalTrack, modalTextPrimary, modalTextSecondary, ::syncLive
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))

                if (pendingDraft) Text("更改尚未应用，输入已保留。", color = MaterialTheme.colorScheme.error, fontSize = 12.sp)
                ComponentEditBottomBar(
                    isContainer = item.type in setOf(ComponentType.CONTAINER_BOX, ComponentType.FOLDER),
                    confirmDelete = confirmDelete,
                    hasChanges = hasChanges,
                    pendingDraft = pendingDraft,
                    accent = palette.accent,
                    tokens = tokens,
                    onArmDelete = { confirmDelete = true },
                    onCancelDelete = { confirmDelete = false },
                    onConfirmDelete = {
                        if (!pendingDraft || syncLive()) {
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
                        if (res == LayoutMutationResult.APPLIED) onDismiss()
                    },
                    onDone = { if (!pendingDraft || syncLive()) onDismiss() }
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
            title = { Text("仍有未应用的更改") },
            text = { Text("输入已保留。可以重试保存，或放弃尚未应用的输入。此前已应用的更改会保留。") },
            confirmButton = { TextButton(onClick = { if (syncLive()) finishExit() }) { Text("重试并继续") } },
            dismissButton = { TextButton(onClick = finishExit) { Text("放弃未应用输入") } }
        )
    }
}

@NonRestartableComposable @Composable
private fun ComponentEditQuickTabs(
    itemType: ComponentType,
    section: String,
    accent: Color,
    modalTrack: Color,
    modalTextSecondary: Color,
    onSelectSection: (String) -> Unit
) {
    val containerActive = section in setOf("容器与行为", "内部排列", "内部尺寸与间距", "图标与文字留白", "文件夹窗口")
    val quickTabs = buildList {
        add("基础" to "内容")
        add("尺寸" to "位置与尺寸")
        add("外观" to "外观")
        if (itemType in setOf(ComponentType.SWITCH_WIFI, ComponentType.SWITCH_BLUETOOTH)) add("控制" to "无线控制方式")
        if (itemType in setOf(ComponentType.CONTAINER_BOX, ComponentType.FOLDER)) add("容器" to "内部排列")
    }
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = 10.dp).clip(RoundedCornerShape(11.dp))
            .background(modalTrack).horizontalScroll(rememberScrollState()).padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        quickTabs.forEach { (tabLabel, targetSection) ->
            val selectedTab = if (targetSection == "内部排列") containerActive else section == targetSection
            QuickTabChip(tabLabel, selectedTab, accent, modalTextSecondary) { onSelectSection(targetSection) }
        }
    }
}

@NonRestartableComposable @Composable
private fun QuickTabChip(
    label: String,
    selected: Boolean,
    accent: Color,
    unselectedColor: Color,
    onClick: () -> Unit
) {
    val bg = if (selected) accent else Color.Transparent
    val fg = if (selected) Color.White else unselectedColor
    val fw = if (selected) FontWeight.SemiBold else FontWeight.Medium
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(bg)
            .clickable(onClick = onClick).padding(horizontal = 11.dp, vertical = 6.dp)
    ) { Text(text = label, fontSize = 11.5.sp, fontWeight = fw, color = fg, maxLines = 1) }
}

@NonRestartableComposable @Composable
private fun ContainerSubSectionTabs(
    itemType: ComponentType,
    section: String,
    accent: Color,
    modalTrack: Color,
    modalTextSecondary: Color,
    onSelectSection: (String) -> Unit
) {
    val subTabs = buildList {
        add("排列" to "内部排列")
        add("留白" to "图标与文字留白")
        if (itemType == ComponentType.FOLDER) add("窗口" to "文件夹窗口")
    }
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        subTabs.forEach { (label, target) ->
            val active = section == target || (target == "内部排列" && section in setOf("容器与行为", "内部尺寸与间距"))
            ContainerSubTabChip(label, active, accent, modalTrack, modalTextSecondary, { onSelectSection(target) }, Modifier.weight(1f))
        }
    }
}

@NonRestartableComposable @Composable
private fun ContainerSubTabChip(
    label: String,
    active: Boolean,
    accent: Color,
    modalTrack: Color,
    modalTextSecondary: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier.clip(RoundedCornerShape(8.dp))
            .background(if (active) accent.copy(alpha = 0.16f) else modalTrack)
            .clickable(onClick = onClick).padding(vertical = 6.dp)
    ) {
        Text(
            label,
            color = if (active) accent else modalTextSecondary,
            fontSize = 11.sp,
            fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
            maxLines = 1
        )
    }
}

@NonRestartableComposable @Composable
private fun ComponentEditQuickFormatBlock(
    item: ComponentItem,
    draft: ComponentEditDraft,
    accent: Color,
    modalTrack: Color,
    modalTextPrimary: Color,
    onSelectPresentationMode: (LauncherCardPresentationMode) -> Unit,
    onSelectOrientation: (ComponentOrientation) -> Unit
) {
    val presentationMode = remember(item.type, draft.intentUri, draft.gridSpanX, draft.gridSpanY, draft.w, draft.h) {
        parseCardPresentationMode(draft.applyTo(item))
    }
    if (presentationMode != null) {
        PropertySectionCard(title = "展现方式") {
            PresentationModeSelectorRow(
                selected = presentationMode,
                accent = accent,
                track = modalTrack,
                textPrimary = modalTextPrimary,
                modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp),
                onSelect = onSelectPresentationMode
            )
        }
    }
    if (supportsVerticalOrientation(item.type)) {
        PropertySectionCard(title = "排布方向") {
            OrientationSelectorRow(
                selected = draft.orientation,
                accent = accent,
                track = modalTrack,
                textPrimary = modalTextPrimary,
                modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp),
                onSelect = onSelectOrientation
            )
        }
    }
}

@Suppress("LongParameterList")
@NonRestartableComposable @Composable
private fun ComponentEditBottomBar(
    isContainer: Boolean,
    confirmDelete: Boolean,
    hasChanges: Boolean,
    pendingDraft: Boolean,
    accent: Color,
    tokens: com.example.globalminusone.ui.panel.PanelOverlayTokens,
    onArmDelete: () -> Unit,
    onCancelDelete: () -> Unit,
    onConfirmDelete: () -> Unit,
    onRevert: () -> Unit,
    onDone: () -> Unit
) {
    val btnShape = RoundedCornerShape(10.dp)
    if (confirmDelete) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                if (isContainer) "删除容器及全部子卡？" else "删除此卡片？",
                color = tokens.danger,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f)
            )
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier.height(38.dp).clip(btnShape).background(tokens.chipBg)
                    .clickable(onClick = onCancelDelete).padding(horizontal = 12.dp)
            ) { Text("取消", color = tokens.textPrimary, fontSize = 12.sp, fontWeight = FontWeight.Medium) }
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier.height(38.dp).clip(btnShape).background(tokens.danger)
                    .clickable(onClick = onConfirmDelete).padding(horizontal = 14.dp)
            ) { Text("确认删除", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold) }
        }
    } else {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier.height(40.dp).clip(btnShape).background(tokens.danger.copy(alpha = 0.12f))
                    .border(0.7.dp, tokens.danger.copy(alpha = 0.28f), btnShape)
                    .clickable(onClick = onArmDelete).padding(horizontal = 12.dp)
            ) { Text("删除", color = tokens.danger, fontSize = 12.5.sp, fontWeight = FontWeight.Medium) }
            if (hasChanges) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier.height(40.dp).clip(btnShape).background(tokens.chipBg)
                        .border(0.8.dp, tokens.border, btnShape).clickable(onClick = onRevert).padding(horizontal = 12.dp)
                ) { Text("还原改动", color = tokens.textSecondary, fontSize = 12.5.sp, fontWeight = FontWeight.Medium) }
            }
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier.weight(1f).height(40.dp).clip(btnShape).background(accent).clickable(onClick = onDone)
            ) { Text(if (pendingDraft) "重试并完成" else "完成", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold) }
        }
    }
}

@NonRestartableComposable @Composable
private fun InlineTwoTapResetPill(
    idleLabel: String,
    confirmLabel: String,
    armed: Boolean,
    tokens: com.example.globalminusone.ui.panel.PanelOverlayTokens,
    onClick: () -> Unit
) {
    val bg = if (armed) tokens.danger.copy(alpha = 0.14f) else tokens.cardBg
    val border = if (armed) tokens.danger.copy(alpha = 0.35f) else tokens.border
    val fg = if (armed) tokens.danger else tokens.textSecondary
    val shape = RoundedCornerShape(10.dp)
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier.fillMaxWidth().clip(shape).background(bg).border(0.7.dp, border, shape)
            .clickable(onClick = onClick).padding(vertical = 8.dp)
    ) { Text(if (armed) confirmLabel else idleLabel, color = fg, fontSize = 11.5.sp, fontWeight = FontWeight.Medium) }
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
    val host = LocalPanelModalHost.current
    val owner = remember { Any() }
    DisposableEffect(host, owner) {
        PanelModalBackHandler.register(owner, PanelModalBackHandler.PRIORITY_PROPERTY_MODAL) {
            if (!host.dismiss()) latestBack()
            true
        }
        onDispose { PanelModalBackHandler.unregister(owner) }
    }
}

@Composable
internal fun PropertySectionCard(title: String? = null, content: @Composable ColumnScope.() -> Unit) {
    val tokens = panelOverlayTokens(LocalPanelPalette.current)
    val shape = RoundedCornerShape(13.dp)
    Column(
        modifier = Modifier.fillMaxWidth().clip(shape).background(tokens.cardBg)
            .border(0.75.dp, tokens.border, shape).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (!title.isNullOrBlank()) {
            Text(title, color = tokens.textSecondary, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
        }
        content()
    }
}

@Composable
private fun WidgetReconfigureRow(
    item: ComponentItem,
    pendingDraft: Boolean,
    onRequireConfirmExit: () -> Unit,
    onLaunchReconfigure: (Int) -> Unit
) {
    if (item.type != ComponentType.APP_WIDGET || item.widgetId <= 0) return
    val context = LocalContext.current
    val canReconfigure by produceState(false, context, item.widgetId) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val info = runCatching {
                android.appwidget.AppWidgetManager.getInstance(context).getAppWidgetInfo(item.widgetId)
            }.getOrNull()
            WidgetBindingPolicy.canReconfigureWidget(item.widgetId, info?.configure != null)
        }
    }
    if (!canReconfigure) return
    OutlinedButton(
        onClick = { if (pendingDraft) onRequireConfirmExit() else onLaunchReconfigure(item.widgetId) },
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(10.dp)
    ) { Text("重新配置小部件…", fontSize = 12.sp, fontWeight = FontWeight.SemiBold) }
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
    val tokens = panelOverlayTokens(LocalPanelPalette.current)
    val shape = RoundedCornerShape(12.dp)
    Row(
        modifier = Modifier.fillMaxWidth().clip(shape).background(tokens.cardBg)
            .border(0.75.dp, tokens.border, shape).padding(horizontal = 12.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, modifier = Modifier.weight(1f), color = tokens.textPrimary, fontSize = 13.sp)
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

/** A direct settings entry owns a boundary, not the invisible parents of the property tree. */
internal fun previousPropertySection(section: String, entrySection: String): String? = when {
    section == entrySection || section.isEmpty() -> null
    section in setOf("内部排列", "内部尺寸与间距", "图标与文字留白", "文件夹窗口") -> "容器与行为"
    else -> ""
}
