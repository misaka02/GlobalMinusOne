package com.example.globalminusone.ui.panel.editor

import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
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
import com.example.globalminusone.ui.panel.gesture.LocalAddAboveComponent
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
    val addAbove = LocalAddAboveComponent.current
    val panelActions = LocalPanelActions.current
    val liveState by repository.collectStateSlice { it.toPanelRenderSnapshot() }
    val originalPageId = remember(repository, item.id) { repository.state.value.pages.getOrNull(pageIndex)?.id.orEmpty() }
    val resolvedPageIndex = liveState.pages.indexOfFirst { it.id == originalPageId }
    val propertyTarget = remember(originalPageId, item.id) { PropertyCardTarget(originalPageId, item.id) }
    var pendingDraft by remember(repository, item.id) { mutableStateOf(false) }
    var exitConfirmation by remember(repository, item.id) { mutableStateOf(false) }
    var pendingExitAction by remember(repository, item.id) { mutableStateOf<(() -> Unit)?>(null) }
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
    val parentContainer = liveChildren.componentPath(item.id)?.dropLast(1)?.lastOrNull()
        ?.let { liveChildren.findComponent(it) }
    var section by remember(item.id, initialSection) { mutableStateOf(resolveInitialComponentEditTab(initialSection)) }
    var confirmation by remember(item.id) { mutableStateOf("") }
    val initialSnapshot = remember(item.id) { item }
    val draft = remember(item.id) { ComponentEditDraft(item) }
    val hasChanges = draft.applyTo(initialSnapshot) != initialSnapshot

    PropertyModalBack {
        if (exitConfirmation) exitConfirmation = false
        else if (confirmation.isNotEmpty()) confirmation = ""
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

    val isLivePreviewSection = section != "重置与删除"
    val modalTitle = draft.titleText.ifBlank { item.type.label }
    val modalSubtitle = if (draft.titleText.isNotBlank()) "卡片属性 · ${item.type.label}" else "卡片属性"

    InspectorSheetContainer(
        config = InspectorSheetConfig(
            title = modalTitle,
            subtitle = modalSubtitle,
            peekLabel = "正在预览画布 · 点击恢复编辑",
            showPeekToggle = isLivePreviewSection
        ),
        accent = palette.accent,
        tokens = tokens,
        onDismiss = ::requestClose
    ) {
        Column(modifier = Modifier.weight(1f, fill = false)) {
                ComponentEditQuickTabs(
                    itemType = item.type,
                    section = section,
                    accent = palette.accent,
                    modalTrack = modalTrack,
                    modalTextSecondary = modalTextSecondary,
                    onSelectSection = { section = it }
                )

                Spacer(modifier = Modifier.height(12.dp))

                Column(
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .verticalScroll(key(section) { rememberScrollState() }),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    when (section) {
                        "内容" -> {
                            ComponentEditQuickFormatBlock(
                                item, draft,
                                isFreePage = liveState.pages.getOrNull(resolvedPageIndex)?.layoutType == PageLayoutType.FREE,
                                hasParentContainer = parentContainer != null,
                                addAbove, pendingDraft, palette.accent, modalTrack, modalTextPrimary,
                                ::applyPresentationModeChoice, ::applyOrientationChoice, { exitConfirmation = true }, onDismiss
                            )
                            ComponentEditContentSection(
                                item, draft, originalPageId, pendingDraft, repository, palette, modalTrack,
                                modalTextPrimary, modalTextSecondary, ::syncLive, ::applyPresentationModeChoice
                            ) { isImage ->
                                if (pendingDraft) {
                                    exitConfirmation = true
                                } else {
                                    val latest = repository.state.value
                                    val page = latest.pages.firstOrNull { it.id == originalPageId }
                                    if (latest.advancedConfig.layoutLocked) {
                                        Toast.makeText(context, "布局已锁定，请先解锁", Toast.LENGTH_SHORT).show()
                                    } else if (page?.components?.findComponent(item.id) != null) {
                                        folderReturn?.clear()
                                        onDismiss()
                                        if (isImage) PanelFileBrowser.requestImage(context, page.id, item.id)
                                        else PanelFileBrowser.requestFile(context, page.id, item.id)
                                    }
                                }
                            }
                            fun launchReconfigure(widgetId: Int) {
                                folderReturn?.clear()
                                onDismiss()
                                panelActions.closePanelForExternalApp?.invoke()
                                runCatching {
                                    context.startActivity(WidgetPickerActivity.createReconfigureIntent(context, widgetId))
                                }.onFailure {
                                    Toast.makeText(context, "无法打开小部件配置页面", Toast.LENGTH_SHORT).show()
                                }
                            }
                            WidgetReconfigureRow(
                                item = item,
                                pendingDraft = pendingDraft,
                                onRequireConfirmExit = {
                                    pendingExitAction = { launchReconfigure(item.widgetId) }
                                    exitConfirmation = true
                                },
                                onLaunchReconfigure = ::launchReconfigure
                            )
                        }
                        "位置与尺寸" -> {
                            ComponentEditGeometrySection(
                                item, draft, liveState, resolvedPageIndex, originalPageId, parentContainer, pendingDraft,
                                repository, palette, modalTrack, modalTextPrimary, modalTextSecondary, ::syncLive,
                                ::applyOrientationChoice, ::reportWriteResult, ::requestClose
                            )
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
                        "外观" -> ComponentEditAppearanceSection(draft, palette, modalTrack, modalTextPrimary, ::syncLive)
                        "无线控制方式" -> {
                            if (systemController != null) RadioControlSettings(systemController)
                            else Text("无线控制器暂不可用，请重新打开卡片属性。", color = modalTextSecondary, fontSize = 12.sp)
                        }
                        "容器与行为", "内部排列", "内部尺寸与间距", "图标与文字留白", "文件夹窗口" -> {
                            ContainerSubSectionTabs(item.type, section, palette.accent, modalTrack, modalTextSecondary) { section = it }
                            ComponentEditContainerSection(
                                section, item, draft, liveState, resolvedPageIndex, liveChildren, repository, palette,
                                modalTrack, modalTextPrimary, modalTextSecondary, ::syncLive
                            ) { section = it }
                        }
                        "重置与删除" -> {
                            PropertyCategoryRow("恢复默认大小", "仅恢复这张卡片的宽高与自动高度", icon = Icons.Rounded.RestartAlt) { confirmation = "恢复默认大小" }
                            PropertyCategoryRow("重置样式", "恢复颜色、透明度、圆角与间距", icon = Icons.Rounded.FormatPaint) { confirmation = "重置样式" }
                            PropertyCategoryRow(
                                "删除卡片",
                                if (item.type in setOf(ComponentType.CONTAINER_BOX, ComponentType.FOLDER)) "容器内的子卡片也会一并删除" else "此操作无法恢复",
                                icon = Icons.Rounded.DeleteOutline,
                                destructive = true
                            ) { confirmation = "删除卡片" }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                if (pendingDraft) Text("更改尚未应用，输入已保留。", color = MaterialTheme.colorScheme.error, fontSize = 12.sp)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (hasChanges) {
                        OutlinedButton(
                            onClick = {
                                val res = repository.tryUpdateComponent(originalPageId, item.id, draft::revertOn)
                                reportWriteResult(res)
                                if (res == LayoutMutationResult.APPLIED) onDismiss()
                            },
                            modifier = Modifier.height(42.dp),
                            shape = RoundedCornerShape(11.dp),
                            border = BorderStroke(0.8.dp, modalBorder),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = modalTextSecondary)
                        ) {
                            Text("还原改动", fontSize = 13.sp, fontWeight = FontWeight.Medium)
                        }
                    }
                    Button(
                        onClick = { if (!pendingDraft || syncLive()) onDismiss() },
                        modifier = Modifier.weight(1f).height(42.dp),
                        shape = RoundedCornerShape(11.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = palette.accent, contentColor = Color.White)
                    ) {
                        Text(if (pendingDraft) "重试并完成" else "完成", fontWeight = FontWeight.SemiBold)
                    }
                }
        }
    }

    if (confirmation.isNotEmpty()) {
        PanelAlertDialog(
            onDismissRequest = { confirmation = "" },
            title = { Text("确认$confirmation？") },
            text = {
                Text(
                    if (confirmation == "删除卡片") {
                        if (item.type in setOf(ComponentType.CONTAINER_BOX, ComponentType.FOLDER)) {
                            "删除后无法恢复，容器内的所有子卡片也会被删除。"
                        } else {
                            "删除这张卡片后无法恢复。"
                        }
                    } else {
                        "此操作将覆盖这张卡片的对应设置。"
                    }
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    if (pendingDraft && !syncLive()) return@TextButton
                    val action = when (confirmation) {
                        "删除卡片" -> CardPropertyAction.DELETE
                        "重置样式" -> CardPropertyAction.RESET_STYLE
                        else -> CardPropertyAction.RESTORE_SIZE
                    }
                    val result = executeCardPropertyAction(repository, propertyTarget, action)
                    reportWriteResult(result)
                    if (result == LayoutMutationResult.APPLIED) {
                        confirmation = ""
                        onDismiss()
                    }
                }) {
                    Text(
                        "确认$confirmation",
                        color = if (confirmation == "删除卡片") MaterialTheme.colorScheme.error else Color.Unspecified
                    )
                }
            },
            dismissButton = { TextButton(onClick = { confirmation = "" }) { Text("取消") } }
        )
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

@Composable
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
        if (itemType in setOf(ComponentType.SWITCH_WIFI, ComponentType.SWITCH_BLUETOOTH)) {
            add("控制" to "无线控制方式")
        }
        if (itemType in setOf(ComponentType.CONTAINER_BOX, ComponentType.FOLDER)) {
            add("容器与行为" to "容器与行为")
        }
        add("更多" to "重置与删除")
    }
    Surface(
        modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
        shape = RoundedCornerShape(11.dp),
        color = modalTrack
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(3.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            quickTabs.forEach { (tabLabel, targetSection) ->
                val selectedTab = if (targetSection == "容器与行为") containerActive else section == targetSection
                Surface(
                    onClick = { onSelectSection(targetSection) },
                    shape = RoundedCornerShape(8.dp),
                    color = if (selectedTab) accent else Color.Transparent
                ) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp)
                    ) {
                        Text(
                            text = tabLabel,
                            fontSize = 11.5.sp,
                            fontWeight = if (selectedTab) FontWeight.SemiBold else FontWeight.Medium,
                            color = if (selectedTab) Color.White else modalTextSecondary,
                            maxLines = 1
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ContainerSubSectionTabs(
    itemType: ComponentType,
    section: String,
    accent: Color,
    modalTrack: Color,
    modalTextSecondary: Color,
    onSelectSection: (String) -> Unit
) {
    val subTabs = buildList {
        add("概览" to "容器与行为")
        add("排列" to "内部排列")
        add("留白" to "图标与文字留白")
        if (itemType == ComponentType.FOLDER) add("窗口" to "文件夹窗口")
    }
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        subTabs.forEach { (label, target) ->
            val active = section == target || (target == "内部排列" && section == "内部尺寸与间距")
            ContainerSubTabChip(label, active, accent, modalTrack, modalTextSecondary, { onSelectSection(target) }, Modifier.weight(1f))
        }
    }
}

@Composable
private fun ContainerSubTabChip(
    label: String,
    active: Boolean,
    accent: Color,
    modalTrack: Color,
    modalTextSecondary: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        onClick = onClick,
        modifier = modifier,
        shape = RoundedCornerShape(8.dp),
        color = if (active) accent.copy(alpha = 0.16f) else modalTrack
    ) {
        Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(vertical = 6.dp)) {
            Text(
                label,
                color = if (active) accent else modalTextSecondary,
                fontSize = 11.sp,
                fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                maxLines = 1
            )
        }
    }
}

@Composable
private fun ComponentEditQuickFormatBlock(
    item: ComponentItem,
    draft: ComponentEditDraft,
    isFreePage: Boolean,
    hasParentContainer: Boolean,
    addAbove: ((String) -> Unit)?,
    pendingDraft: Boolean,
    accent: Color,
    modalTrack: Color,
    modalTextPrimary: Color,
    onSelectPresentationMode: (LauncherCardPresentationMode) -> Unit,
    onSelectOrientation: (ComponentOrientation) -> Unit,
    onRequireDraftExit: () -> Unit,
    onDismiss: () -> Unit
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
    if (addAbove != null && !isFreePage && !hasParentContainer) {
        PropertyCategoryRow("在上方添加卡片", "在当前卡片之前插入", icon = Icons.Rounded.Add) {
            if (pendingDraft) onRequireDraftExit() else { addAbove(item.id); onDismiss() }
        }
    }
}

internal fun resolveInitialComponentEditTab(initialSection: String): String = when (initialSection) {
    "", "内容" -> "内容"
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
    Surface(
        shape = RoundedCornerShape(13.dp),
        color = tokens.cardBg,
        border = BorderStroke(0.75.dp, tokens.border),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (!title.isNullOrBlank()) {
                Text(title, color = tokens.textSecondary, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
            }
            content()
        }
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
    PropertyCategoryRow(
        title = "重新配置小部件",
        description = "打开该小部件自带的配置页面以修改内容或样式",
        icon = Icons.Rounded.Tune
    ) {
        if (pendingDraft) onRequireConfirmExit() else onLaunchReconfigure(item.widgetId)
    }
}

@Composable
internal fun PropertyCategoryRow(
    title: String,
    description: String,
    icon: ImageVector? = null,
    destructive: Boolean = false,
    onClick: () -> Unit
) {
    val palette = LocalPanelPalette.current
    val tokens = panelOverlayTokens(palette)
    val cardBg = if (destructive) tokens.danger.copy(alpha = if (palette.isDark) 0.14f else 0.08f) else tokens.cardBg
    val borderColor = if (destructive) tokens.danger.copy(alpha = 0.28f) else tokens.border
    val iconColor = if (destructive) tokens.danger else palette.accent
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(13.dp),
        color = cardBg,
        border = BorderStroke(0.75.dp, borderColor),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (icon != null) {
                Surface(
                    shape = RoundedCornerShape(9.dp),
                    color = iconColor.copy(alpha = if (palette.isDark) 0.18f else 0.12f),
                    modifier = Modifier.size(34.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(icon, contentDescription = null, tint = iconColor, modifier = Modifier.size(18.dp))
                    }
                }
            }
            Column(Modifier.weight(1f)) {
                Text(
                    title,
                    color = if (destructive) tokens.danger else tokens.textPrimary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Text(description, color = tokens.textSecondary, fontSize = 11.sp)
            }
            Icon(
                Icons.Rounded.KeyboardArrowRight,
                contentDescription = null,
                tint = tokens.textSecondary.copy(alpha = 0.7f),
                modifier = Modifier.size(18.dp)
            )
        }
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
    val tokens = panelOverlayTokens(LocalPanelPalette.current)
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = tokens.cardBg,
        border = BorderStroke(0.75.dp, tokens.border),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(label, modifier = Modifier.weight(1f), color = tokens.textPrimary, fontSize = 13.sp)
            Switch(checked = checked, onCheckedChange = onChange)
        }
    }
}

/** A direct settings entry owns a boundary, not the invisible parents of the property tree. */
internal fun previousPropertySection(section: String, entrySection: String): String? = when {
    section == entrySection || section.isEmpty() -> null
    section in setOf("内部排列", "内部尺寸与间距", "图标与文字留白", "文件夹窗口") -> "容器与行为"
    else -> ""
}
