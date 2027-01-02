package com.example.globalminusone.ui.panel.editor

import android.content.Context
import android.widget.Toast
import com.example.globalminusone.core.ports.ActionPickerKind
import com.example.globalminusone.core.ports.PhotoCubePickerRequest
import com.example.globalminusone.data.ComponentItem
import com.example.globalminusone.data.ComponentType
import com.example.globalminusone.data.ContainerLayoutType
import com.example.globalminusone.data.policy.AppDrawerCardSpec
import com.example.globalminusone.data.policy.AppKeyboardLauncherSpec
import com.example.globalminusone.data.policy.GENERIC_CARD_POD_URI_PREFIX
import com.example.globalminusone.data.policy.LauncherCardPresentationMode
import com.example.globalminusone.system.file.PanelFileBrowser
import com.example.globalminusone.ui.shared.activityEntryRequestsOrNull

internal fun dispatchCatalogCategory(catId: Int, context: Context, host: AddCatalogHost) {
    if (dispatchLaunchOrContainerCategory(catId, context, host)) return
    if (dispatchDisplayOrCardCategory(catId, host)) return
    dispatchControlOrSubPanelCategory(catId, context, host)
}

private fun dispatchLaunchOrContainerCategory(catId: Int, context: Context, host: AddCatalogHost): Boolean {
    when (catId) {
        1 -> host.onOpenSubPage("APP")
        2 -> host.onSelectAction(ActionPickerKind.ACTIVITY)
        3 -> host.onOpenSubPage("SHORTCUT")
        4 -> host.onOpenSubPage("WEBSITE")
        5 -> host.onSelectAction(ActionPickerKind.CONTACT)
        6 -> host.onOpenSubPage("FILE")
        7 -> host.onOpenSubPage("SHELL")
        8 -> requestImageOrCube(context, host, launchCube = false)
        15 -> requestImageOrCube(context, host, launchCube = true)
        9 -> {
            host.folderReturn?.clear()
            host.targetPageId?.let(host.onRequestBindWidget)
            host.onDismiss()
        }
        24 -> host.onAddAndDismiss(
            ComponentItem(
                type = ComponentType.CONTAINER_BOX, title = "网格容器", containerColumns = 4,
                containerLayout = ContainerLayoutType.GRID, showTitle = true, w = 32, h = 12, autoHeight = true
            ),
            "已添加网格容器（默认4列）"
        )
        10 -> host.onAddAndDismiss(
            ComponentItem(
                type = ComponentType.CONTAINER_BOX, title = "自由容器", containerColumns = 4,
                containerLayout = ContainerLayoutType.FREE, showTitle = true, w = 32, h = 12, autoHeight = true
            ),
            "已添加自由容器"
        )
        23 -> host.onAddAndDismiss(
            ComponentItem(
                type = ComponentType.FOLDER, title = "文件夹", containerColumns = 4,
                containerLayout = ContainerLayoutType.GRID, showTitle = false, w = 8, h = 8, autoHeight = true
            ),
            "已添加文件夹"
        )
        else -> return false
    }
    return true
}

private fun dispatchDisplayOrCardCategory(catId: Int, host: AddCatalogHost): Boolean {
    when (catId) {
        11 -> host.onAddAndDismiss(
            ComponentItem(type = ComponentType.OPERATION_BAR, title = "操作栏", showTitle = false, w = 32, h = 4),
            "已添加操作栏"
        )
        12 -> host.onAddAndDismiss(
            ComponentItem(
                type = ComponentType.TEXT_LABEL, title = "文字", textContent = "自定义文字",
                showTitle = true, w = 32, h = 5, autoHeight = true
            ),
            "已添加文字卡"
        )
        13 -> host.onAddAndDismiss(
            ComponentItem(type = ComponentType.HITOKOTO_CARD, title = "一言", showTitle = true, w = 32, h = 7),
            "已添加一言卡片"
        )
        14 -> host.onAddAndDismiss(
            ComponentItem(
                type = ComponentType.NOTE_CARD, title = "便签", textContent = "随手记便签",
                showTitle = true, w = 32, h = 12
            ),
            "已添加便签卡片"
        )
        16 -> host.onAddAndDismiss(
            ComponentItem(
                type = ComponentType.APP_DRAWER_CARD, title = "应用抽屉", showTitle = false,
                w = 8, h = 8, gridSpanX = 1, gridSpanY = 1,
                intentUri = AppDrawerCardSpec(LauncherCardPresentationMode.POPUP_ICON).encodeToIntentUri()
            ),
            "已添加应用抽屉图标"
        )
        30 -> host.onAddAndDismiss(
            ComponentItem(
                type = ComponentType.APP_KEYBOARD_LAUNCHER, title = "键盘快启", showTitle = false,
                w = 8, h = 8, gridSpanX = 1, gridSpanY = 1,
                intentUri = AppKeyboardLauncherSpec(presentationMode = LauncherCardPresentationMode.POPUP_ICON).encodeToIntentUri()
            ),
            "已添加键盘快启图标"
        )
        else -> return false
    }
    return true
}

private val TOOL_POD_CATALOG = mapOf(
    34 to (ComponentType.CALCULATOR_CARD to "轻量计算器"),
    35 to (ComponentType.COUNTDOWN_CARD to "悬浮倒计时"),
    36 to (ComponentType.QR_CODE_CARD to "剪贴板二维码"),
    37 to (ComponentType.TRANSFER_STASH_CARD to "临时中转站"),
    38 to (ComponentType.MEDIA_CONTROL_CARD to "媒体播控")
)

private fun dispatchControlOrSubPanelCategory(catId: Int, context: Context, host: AddCatalogHost) {
    TOOL_POD_CATALOG[catId]?.let { (type, title) ->
        addToolPod(type, title, host)
        return
    }
    when (catId) {
        17 -> host.onAddAndDismiss(
            ComponentItem(type = ComponentType.STAT_BATTERY_BAR, title = "剩余电量", showTitle = true, w = 10, h = 6),
            "已添加电量条"
        )
        18 -> host.onOpenSubPage("VOLUME_STYLE")
        19 -> host.onOpenSubPage("BRIGHTNESS_STYLE")
        20 -> host.onAddAndDismiss(
            ComponentItem(type = ComponentType.RECENT_APPS_CARD, title = "最近运行", showTitle = true, w = 32, h = 8),
            "已添加最近运行卡片"
        )
        21 -> host.onOpenSubPage("SWITCH")
        22 -> host.onOpenSubPage("STAT")
        25 -> host.onAddAndDismiss(
            ComponentItem(
                type = ComponentType.STAT_BATTERY_DETAIL, title = ComponentType.STAT_BATTERY_DETAIL.label,
                w = ComponentType.STAT_BATTERY_DETAIL.defaultW, h = ComponentType.STAT_BATTERY_DETAIL.defaultH
            ),
            "已添加电量详情"
        )
        28 -> host.onOpenSubPage("SYSTEM_ACTION")
        29 -> host.onAddAndDismiss(
            ComponentItem(
                type = ComponentType.CLIPBOARD_CARD, title = "剪贴板", showTitle = true,
                w = ComponentType.CLIPBOARD_CARD.defaultW, h = ComponentType.CLIPBOARD_CARD.defaultH
            ),
            "已添加剪贴板卡片"
        )
        33 -> handleAddSubPanelEntry(context, host)
        39 -> host.onOpenSubPage("CUSTOM_CARD")
        40 -> host.onAddAndDismiss(
            ComponentItem(
                type = ComponentType.AI_AGENT_CARD,
                title = "AI 管家",
                showTitle = false,
                w = ComponentType.AI_AGENT_CARD.defaultW,
                h = ComponentType.AI_AGENT_CARD.defaultH
            ),
            "已添加 AI 管家卡片"
        )
    }
}

private fun addToolPod(type: ComponentType, title: String, host: AddCatalogHost) {
    host.onAddAndDismiss(
        ComponentItem(
            type = type,
            title = title,
            showTitle = false,
            w = 8,
            h = 8,
            gridSpanX = 1,
            gridSpanY = 1,
            intentUri = "${GENERIC_CARD_POD_URI_PREFIX}mode=POPUP_ICON"
        ),
        "已添加「$title」"
    )
}

private fun handleAddSubPanelEntry(context: Context, host: AddCatalogHost) {
    val cur = host.repository.state.value
    if (cur.subPanels.isNotEmpty() || cur.subPanelLibrary.isNotEmpty()) {
        host.onOpenSubPage("SUB_PANEL_ENTRY")
        return
    }
    var createdSubPanel: com.example.globalminusone.data.operations.SubPanelConfig? = null
    val ok = createSubPanelAndPlaceEntry(
        repository = host.repository,
        create = { host.repository.createSubPanel("子面板").also { createdSubPanel = it } },
        successMessage = { "已添加子面板「${it.name}」" },
        onAddEntry = host.onAddAndDismiss,
        onRollbackFailed = { orphan ->
            Toast.makeText(
                context,
                "添加入口失败，且新建子面板「${orphan.name}」未能自动清理，请手动检查",
                Toast.LENGTH_LONG
            ).show()
        }
    )
    if (!ok && createdSubPanel == null) {
        Toast.makeText(context, "编辑未解锁或已达子面板上限", Toast.LENGTH_SHORT).show()
    }
}

private fun requestImageOrCube(context: Context, host: AddCatalogHost, launchCube: Boolean) {
    val latest = host.repository.state.value
    if (latest.advancedConfig.layoutLocked) {
        Toast.makeText(context, "布局已锁定，请先解锁", Toast.LENGTH_SHORT).show()
        return
    }
    val page = latest.pages.firstOrNull { it.id == host.targetPageId } ?: return
    if (launchCube) {
        val launched = context.activityEntryRequestsOrNull()?.openPhotoCubePicker(
            PhotoCubePickerRequest(
                pageId = page.id,
                containerId = host.targetContainerId,
                beforeComponentId = host.beforeComponentId,
                targetGridCol = host.targetGridCell?.first,
                targetGridRow = host.targetGridCell?.second
            )
        ) == true
        if (launched) {
            host.folderReturn?.clear()
            host.onDismiss()
        } else {
            Toast.makeText(context, "无法打开图片魔方选择器", Toast.LENGTH_SHORT).show()
        }
    } else {
        host.folderReturn?.clear()
        host.onDismiss()
        PanelFileBrowser.requestImage(
            context,
            page.id,
            targetContainerId = host.targetContainerId,
            beforeId = host.beforeComponentId,
            targetGridCell = host.targetGridCell
        )
    }
}
