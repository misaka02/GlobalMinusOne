package com.example.globalminusone.ui.panel.editor

import com.example.globalminusone.ActionPickerKind
import com.example.globalminusone.ActionPickerRequest
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import com.example.globalminusone.data.policy.TabletAdaptiveUiPolicy
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import com.example.globalminusone.ui.AppIcons as Icons
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.globalminusone.data.ComponentItem
import com.example.globalminusone.data.ComponentType
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.system.AppAndIntentLauncher
import com.example.globalminusone.system.DeviceShortcutDiscovery
import com.example.globalminusone.system.DeviceShortcutsSnapshot
import com.example.globalminusone.system.InstalledAppInfo
import com.example.globalminusone.system.file.PanelFileBrowser
import com.example.globalminusone.ui.motion.overlayScrim
import com.example.globalminusone.ui.motion.overlaySheetMotion
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.example.globalminusone.ui.panel.container.LocalFolderReturnState
import com.example.globalminusone.ui.panel.LocalPanelPalette

data class AddCategoryItem(
    val id: Int,
    val name: String,
    val icon: ImageVector,
    val desc: String = "",
    val group: String = "常用直达"
)

@Composable
fun AddComponentModal(
    currentPageIndex: Int,
    repository: MinusOneRepository,
    onRequestBindWidget: (pageId: String) -> Unit,
    onDismiss: () -> Unit,
    targetContainerId: String? = null,
    beforeComponentId: String? = null,
    targetGridCell: Pair<Int, Int>? = null,
    onComplete: () -> Unit = onDismiss
) {
    val context = LocalContext.current
    val folderReturn = LocalFolderReturnState.current
    val pendingCustomCardImport by com.example.globalminusone.data.customcard.CustomCardPanelImportBridge
        .pending
        .collectAsState()
    // Keep the destination for this modal's lifetime even if the pager moves or pages change.
    val targetPageId = remember(repository) {
        val pendingPageId = pendingCustomCardImport?.target?.pageId
        val pages = repository.state.value.pages
        if (pendingPageId != null && pages.any { it.id == pendingPageId }) {
            pendingPageId
        } else {
            pages.getOrNull(currentPageIndex)?.id
        }
    }
    var activeSubPage by remember {
        mutableStateOf(if (pendingCustomCardImport != null) "CUSTOM_CARD" else null)
    }
    LaunchedEffect(pendingCustomCardImport) {
        if (pendingCustomCardImport != null) activeSubPage = "CUSTOM_CARD"
    }
    var categoryQuery by remember { mutableStateOf("") }
    var shortcutSnapshot by remember { mutableStateOf<DeviceShortcutsSnapshot?>(null) }
    var loadingShortcuts by remember { mutableStateOf(false) }
    var selectedGroup by rememberSaveable { mutableStateOf("全部") }
    var installedApps by remember { mutableStateOf<List<InstalledAppInfo>>(emptyList()) }
    LaunchedEffect(activeSubPage) {
        if (activeSubPage == "SHORTCUT" && shortcutSnapshot == null) {
            loadingShortcuts = true
            shortcutSnapshot = withContext(Dispatchers.IO) { DeviceShortcutDiscovery.scan(context) }
            loadingShortcuts = false
        }
    }
    var websiteTitle by remember { mutableStateOf("") }
    var websiteUrl by remember { mutableStateOf("https://") }

    LaunchedEffect(activeSubPage) {
        if (activeSubPage == "APP" && installedApps.isEmpty()) {
            installedApps = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                AppAndIntentLauncher.getInstalledApps(context)
            }
        }
    }

    val categories = remember {
        listOf(
            // 常用直达
            AddCategoryItem(1, "应用", Icons.Rounded.Apps, "已安装的应用与小窗入口", "常用直达"),
            AddCategoryItem(23, "文件夹", Icons.Rounded.Folder, "缩略图标预览，点击展开子卡片", "常用直达"),
            AddCategoryItem(3, "快捷方式", Icons.Rounded.FlashlightOn, "读取本机快捷入口与实用动作", "常用直达"),
            AddCategoryItem(7, "Shell 命令", Icons.Rounded.Bolt, "一键执行脚本（普通/Shizuku/Root）", "常用直达"),
            AddCategoryItem(28, "识屏与系统动作", Icons.Rounded.CropFree, "区域截屏/全局识屏/小布识屏/锁屏/截图等", "常用直达"),
            AddCategoryItem(9, "桌面小部件", Icons.Rounded.Widgets, "嵌入系统桌面 AppWidget", "常用直达"),
            AddCategoryItem(4, "网站书签", Icons.Rounded.Language, "网址快捷入口与独立浏览器", "常用直达"),
            AddCategoryItem(6, "文件与目录", Icons.Rounded.Folder, "面板内文件浏览或文件快捷卡", "常用直达"),
            // 容器与排版
            AddCategoryItem(24, "网格容器", Icons.Rounded.GridView, "页面内多列网格自动排布子项", "容器与排版"),
            AddCategoryItem(10, "自由容器", Icons.Rounded.Dashboard, "页面内自由坐标与缩放摆放子项", "容器与排版"),
            AddCategoryItem(33, "子面板入口", Icons.Rounded.Layers, "点击切换至独立/继承尺寸子面板，支持嵌套", "容器与排版"),
            AddCategoryItem(16, "应用抽屉", Icons.Rounded.Apps, "带首字母索引的全部应用网格", "容器与排版"),
            AddCategoryItem(30, "键盘快启", Icons.Rounded.Keyboard, "免系统输入法，按首字母/拼写/数字/九宫格快速定位启动应用", "容器与排版"),
            AddCategoryItem(20, "最近运行", Icons.Rounded.History, "快速切换近期使用的应用", "容器与排版"),
            AddCategoryItem(11, "底部操作栏", Icons.Rounded.Dashboard, "快捷加号与面板菜单栏", "容器与排版"),
            // 系统控制与状态
            AddCategoryItem(21, "控制中心开关", Icons.Rounded.Tune, "Wi-Fi/蓝牙/手电筒/响铃等", "系统控制与状态"),
            AddCategoryItem(18, "音量控制", Icons.Rounded.VolumeUp, "支持横条 / 竖条 / 单图标弹出", "系统控制与状态"),
            AddCategoryItem(19, "亮度控制", Icons.Rounded.BrightnessMedium, "支持横条 / 竖条 / 单图标弹出", "系统控制与状态"),
            AddCategoryItem(17, "电池电量条", Icons.Rounded.BatteryChargingFull, "实时电量百分比，点击展开活动/功耗/网速监控", "系统控制与状态"),
            AddCategoryItem(25, "电量详情", Icons.Rounded.BatteryChargingFull, "实时电量、温度与电压，点击展开活动与功耗监控", "系统控制与状态"),
            AddCategoryItem(22, "硬件与使用统计", Icons.Rounded.Storage, "网速/内存/使用排行（支持各应用详情、24h分布与活跃活动）", "系统控制与状态"),
            // 内容与高级工具
            AddCategoryItem(14, "随手便签", Icons.Rounded.EditNote, "随时记录与编辑文本笔记", "内容与高级工具"),
            AddCategoryItem(29, "剪贴板卡片", Icons.Rounded.ContentPaste, "最近剪贴历史快速查看与复制", "内容与高级工具"),
            AddCategoryItem(34, "轻量计算器", Icons.Rounded.Calculate, "侧滑即算，支持括号运算与结果一键复制", "内容与高级工具"),
            AddCategoryItem(35, "悬浮倒计时", Icons.Rounded.AccessTime, "常用预设倒计时，收起面板继续计时", "内容与高级工具"),
            AddCategoryItem(36, "剪贴板转二维码", Icons.Rounded.QrCodeScanner, "剪贴板链接或文本瞬间生成离线二维码", "内容与高级工具"),
            AddCategoryItem(37, "临时中转站", Icons.Rounded.SwapHoriz, "跨应用暂存图文与分享内容，支持阅后即焚", "内容与高级工具"),
            AddCategoryItem(39, "自定义卡片", Icons.Rounded.Code, "导入并运行自定义 JSON / HTML·JS 功能卡片，内置指南与官方示例", "内容与高级工具"),
            AddCategoryItem(40, "AI 管家", Icons.Rounded.AutoAwesome, "内置流式对话、运行诊断与截屏识图快捷卡片", "内容与高级工具"),
            AddCategoryItem(38, "媒体播控", Icons.Rounded.PlayArrow, "切歌、播放暂停、音量步进与音频输出切换", "系统控制与状态"),
            AddCategoryItem(8, "单张图片", Icons.Rounded.Image, "展示自定义相册图片", "内容与高级工具"),
            AddCategoryItem(15, "图片魔方", Icons.Rounded.ViewAgenda, "多图自动轮播或点击翻页", "内容与高级工具"),
            AddCategoryItem(12, "文字标签", Icons.Rounded.TextFields, "自定义标题或分组说明文字", "内容与高级工具"),
            AddCategoryItem(13, "每日一言", Icons.Rounded.FormatQuote, "随机展示精选句子", "内容与高级工具"),
            AddCategoryItem(5, "联系人直拨", Icons.Rounded.Person, "一键查看或呼叫指定联系人", "内容与高级工具"),
            AddCategoryItem(2, "应用活动 (Activity)", Icons.Rounded.Explore, "直达应用内公开页面", "内容与高级工具")
        )
    }

    fun addAndDismiss(item: ComponentItem, toastMsg: String): Boolean {
        val pageId = targetPageId
        val pageIndex = repository.state.value.pages.indexOfFirst { it.id == pageId }
        val prepared = if (pageIndex >= 0) repository.prepareNewComponent(pageIndex, item, targetContainerId) else item
        if (pageId == null || !repository.placeMenuComponent(pageId, targetContainerId, prepared, beforeComponentId, targetGridCell)) {
            Toast.makeText(context, "原页面、容器或插入位置已失效，未添加卡片", Toast.LENGTH_SHORT).show()
            return false
        }
        repository.selectComponent(prepared.id)
        Toast.makeText(context, toastMsg, Toast.LENGTH_SHORT).show()
        onComplete()
        return true
    }
    fun selectAction(kind: ActionPickerKind, shortcutComponent: String? = null) {
        val latest = repository.state.value
        val pageId = targetPageId?.takeIf { id -> latest.pages.any { it.id == id } } ?: return
        if (latest.advancedConfig.layoutLocked) return
        folderReturn?.clear()
        onComplete()
        com.example.globalminusone.service.OverlayService.start(context, com.example.globalminusone.service.OverlayService.ACTION_CLOSE_PANEL)
        context.startActivity(
            ActionPickerRequest(kind, pageId, targetContainerId, beforeComponentId, shortcutComponent,
                targetGridCell?.first ?: -1, targetGridCell?.second ?: -1).createIntent(context)
        )
    }

    val palette = LocalPanelPalette.current
    val tokens = com.example.globalminusone.ui.panel.panelOverlayTokens(palette)
    val sheetBg = tokens.sheetBg
    val itemBg = tokens.cardBg
    val inputBg = tokens.inputBg
    val itemBorderColor = tokens.border
    val primaryText = tokens.textPrimary
    val secondaryText = tokens.textSecondary
    val bodyText = tokens.textPrimary
    PropertyModalBack { if (activeSubPage != null) activeSubPage = null else onDismiss() }

    com.example.globalminusone.theme.SettingsTheme(darkTheme = palette.isDark) {
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .overlayScrim(Color.Black, 0.36f)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null
            ) { onDismiss() },
        contentAlignment = Alignment.BottomCenter
    ) {
        val modalMaxWidthDp = TabletAdaptiveUiPolicy.resolveModalSheetMaxWidthDp(maxWidth.value)
        Surface(
            modifier = Modifier
                .then(if (modalMaxWidthDp != null) Modifier.widthIn(max = modalMaxWidthDp.dp) else Modifier)
                .fillMaxWidth()
                .fillMaxHeight(0.82f)
                .overlaySheetMotion()
                .clip(RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null
                ) {},
            color = sheetBg,
            contentColor = primaryText,
            border = androidx.compose.foundation.BorderStroke(1.dp, itemBorderColor),
            shadowElevation = 10.dp,
            shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 16.dp, vertical = 12.dp)
            ) {
                Box(
                    Modifier
                        .align(Alignment.CenterHorizontally)
                        .padding(bottom = 8.dp)
                        .size(width = 36.dp, height = 4.dp)
                        .clip(androidx.compose.foundation.shape.CircleShape)
                        .background(tokens.handle)
                )
                // 顶部标题与返回/关闭
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (activeSubPage != null) {
                            Surface(
                                onClick = { activeSubPage = null },
                                shape = androidx.compose.foundation.shape.CircleShape,
                                color = tokens.chipBg,
                                modifier = Modifier.size(34.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        Icons.Rounded.ArrowBack,
                                        contentDescription = "返回",
                                        tint = bodyText,
                                        modifier = Modifier.size(17.dp)
                                    )
                                }
                            }
                            Spacer(modifier = Modifier.width(8.dp))
                        }
                        Text(
                            text = when (activeSubPage) {
                                "APP" -> "选择应用"
                                "SHORTCUT" -> "选择或读取本机快捷方式"
                                "SYSTEM_ACTION" -> "识屏与系统动作"
                                "SWITCH" -> "通知栏开关"
                                "STAT" -> "系统与硬件统计"
                                "WEBSITE" -> "添加网址"
                                "FILE" -> "选择文件组件"
                                "SHELL" -> "添加 Shell 命令卡"
                                "SUB_PANEL_ENTRY" -> "添加子面板入口"
                                "CUSTOM_CARD" -> "选择自定义卡片"
                                "VOLUME_STYLE" -> "选择音量样式"
                                "BRIGHTNESS_STYLE" -> "选择亮度样式"
                                else -> if (targetContainerId != null) "向容器添加项目"
                                else if (targetGridCell != null) "添加至第${targetGridCell.second + 1}行 · 第${targetGridCell.first + 1}列"
                                else "添加组件"
                            },
                            color = primaryText,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    IconButton(onClick = onDismiss, modifier = Modifier.size(40.dp)) {
                        Icon(Icons.Rounded.Close, "关闭", tint = secondaryText, modifier = Modifier.size(18.dp))
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    when (activeSubPage) {
                        "CUSTOM_CARD" -> com.example.globalminusone.ui.panel.customcard.AddComponentCustomCardSubPage(
                            repository = repository,
                            accent = palette.accent,
                            primaryText = primaryText,
                            secondaryText = secondaryText,
                            itemBg = itemBg,
                            itemBorderColor = itemBorderColor,
                            onAdd = ::addAndDismiss,
                            onDismissModal = onDismiss,
                            targetPageId = targetPageId,
                            targetContainerId = targetContainerId,
                            beforeComponentId = beforeComponentId,
                            targetGridCell = targetGridCell,
                            initialImport = pendingCustomCardImport,
                            onConsumeInitialImport = {
                                pendingCustomCardImport?.let {
                                    com.example.globalminusone.data.customcard.CustomCardPanelImportBridge.consume(it.sequence)
                                }
                            }
                        )
                        "SHELL" -> AddComponentShellSubPage(
                            accent = palette.accent,
                            bodyText = bodyText,
                            secondaryText = secondaryText,
                            onAdd = ::addAndDismiss
                        )
                        "SUB_PANEL_ENTRY" -> SubPanelAddEntrySubPage(
                            repository = repository,
                            palette = palette,
                            primaryText = primaryText,
                            secondaryText = secondaryText,
                            itemBg = itemBg,
                            itemBorderColor = itemBorderColor,
                            onAddEntry = ::addAndDismiss
                        )
                        "VOLUME_STYLE" -> AddComponentSliderStyleSubPage(
                            isVolume = true,
                            accent = palette.accent,
                            primaryText = primaryText,
                            secondaryText = secondaryText,
                            itemBg = itemBg,
                            itemBorderColor = itemBorderColor,
                            onAdd = ::addAndDismiss
                        )
                        "BRIGHTNESS_STYLE" -> AddComponentSliderStyleSubPage(
                            isVolume = false,
                            accent = palette.accent,
                            primaryText = primaryText,
                            secondaryText = secondaryText,
                            itemBg = itemBg,
                            itemBorderColor = itemBorderColor,
                            onAdd = ::addAndDismiss
                        )
                        "FILE" -> {
                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Text("文件在当前负一屏面板内浏览和预览。", color = bodyText, fontSize = 13.sp)
                                Surface(
                                    onClick = {
                                        addAndDismiss(ComponentItem(type = ComponentType.FILE_BROWSER, title = "文件浏览", iconName = "folder", w = 32, h = 8), "已添加文件浏览入口")
                                    },
                                    shape = RoundedCornerShape(12.dp),
                                    color = itemBg,
                                    border = BorderStroke(0.8.dp, itemBorderColor),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Row(
                                        Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        Icon(Icons.Rounded.Folder, null, tint = palette.accent, modifier = Modifier.size(20.dp))
                                        Column {
                                            Text("文件浏览器 · 浏览已授权目录", color = primaryText, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                            Text("在负一屏内嵌可拖拽小窗浏览目录与文件", color = secondaryText, fontSize = 11.sp)
                                        }
                                    }
                                }
                                Surface(
                                    onClick = {
                                        val latest = repository.state.value
                                        if (latest.advancedConfig.layoutLocked) {
                                            Toast.makeText(context, "布局已锁定，请先解锁", Toast.LENGTH_SHORT).show()
                                        } else latest.pages.firstOrNull { it.id == targetPageId }?.let { page ->
                                            folderReturn?.clear()
                                            onDismiss()
                                            PanelFileBrowser.requestFile(
                                                context,
                                                page.id,
                                                targetContainerId = targetContainerId,
                                                beforeId = beforeComponentId,
                                                targetGridCell = targetGridCell
                                            )
                                        }
                                    },
                                    shape = RoundedCornerShape(12.dp),
                                    color = palette.accent.copy(alpha = 0.12f),
                                    border = BorderStroke(0.8.dp, palette.accent.copy(alpha = 0.28f)),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Row(
                                        Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        Icon(Icons.Rounded.Add, null, tint = palette.accent, modifier = Modifier.size(20.dp))
                                        Column {
                                            Text(
                                                "选择具体文件 · 创建文件快捷卡",
                                                color = primaryText,
                                                fontSize = 13.sp,
                                                fontWeight = FontWeight.SemiBold
                                            )
                                            Text("系统选择器仅用于选取文件，取消不会创建卡片", color = secondaryText, fontSize = 11.sp)
                                        }
                                    }
                                }
                            }
                        }
                        "APP" -> AddComponentAppSubPage(
                            installedApps = installedApps,
                            accent = palette.accent,
                            primaryText = primaryText,
                            secondaryText = secondaryText,
                            itemBg = itemBg,
                            itemBorderColor = itemBorderColor,
                            onAdd = ::addAndDismiss
                        )
                        "SHORTCUT" -> AddComponentShortcutSubPage(
                            shortcutSnapshot = shortcutSnapshot,
                            loadingShortcuts = loadingShortcuts,
                            accent = palette.accent,
                            primaryText = primaryText,
                            secondaryText = secondaryText,
                            itemBg = itemBg,
                            itemBorderColor = itemBorderColor,
                            onSelectAction = { kind, shortcutComponent -> selectAction(kind, shortcutComponent) },
                            onOpenShell = { activeSubPage = "SHELL" },
                            onAdd = ::addAndDismiss
                        )
                        "SYSTEM_ACTION" -> {
                            val systemActions = listOf(
                                ComponentType.ACTION_REGION_SCREENSHOT to "自由框选区域、标注、保存、识字、原位翻译或提图",
                                ComponentType.ACTION_SCREEN_ASSISTANT to "仿 ColorOS 小布识屏：屏幕选字、局部翻译、多图提取",
                                ComponentType.ACTION_BREENO_TOUCH to "探测并调用系统小布识屏（无障碍 / Shizuku / Root，与内置独立）",
                                ComponentType.ACTION_SCREENSHOT to "触发系统整屏截屏",
                                ComponentType.ACTION_LOCK to "一键锁屏",
                                ComponentType.ACTION_HOME to "返回系统桌面",
                                ComponentType.ACTION_BACK to "收起面板",
                                ComponentType.ACTION_RECENTS to "打开最近任务多任务界面",
                                ComponentType.ACTION_NOTIFICATIONS to "下拉展开系统通知栏",
                                ComponentType.ACTION_VOICE_ASSIST to "唤起系统默认语音助手",
                                ComponentType.ACTION_WECHAT_SCAN to "直达微信扫一扫界面"
                            )
                            LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                items(systemActions, key = { it.first.cnum }) { (actionType, desc) ->
                                    Surface(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(8.dp))
                                            .clickable {
                                                addAndDismiss(
                                                    ComponentItem(
                                                        type = actionType,
                                                        title = actionType.label,
                                                        w = actionType.defaultW,
                                                        h = actionType.defaultH
                                                    ),
                                                    "已添加「${actionType.label}」"
                                                )
                                            },
                                        color = itemBg,
                                        shape = RoundedCornerShape(8.dp)
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(12.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(text = actionType.label, color = primaryText, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                                Text(text = desc, color = secondaryText, fontSize = 10.sp)
                                            }
                                            Spacer(modifier = Modifier.width(8.dp))
                                            Icon(
                                                Icons.Rounded.Add,
                                                contentDescription = null,
                                                tint = palette.accent,
                                                modifier = Modifier.size(18.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        "SWITCH", "STAT" -> {
                            val items = if (activeSubPage == "SWITCH") {
                                listOf(
                                    ComponentType.SWITCH_WIFI, ComponentType.SWITCH_BLUETOOTH, ComponentType.SWITCH_TORCH,
                                    ComponentType.SWITCH_RINGER, ComponentType.SWITCH_MUTE, ComponentType.SWITCH_VIBRATE,
                                    ComponentType.SWITCH_LOCATION, ComponentType.SWITCH_HOTSPOT, ComponentType.SWITCH_NFC,
                                    ComponentType.SWITCH_AIRPLANE, ComponentType.SWITCH_AUTO_BRIGHTNESS, ComponentType.SWITCH_AUTO_ROTATE,
                                    ComponentType.SWITCH_KEEP_AWAKE, ComponentType.SWITCH_EYE_CARE
                                )
                            } else {
                                listOf(
                                    ComponentType.STAT_BATTERY_BAR, ComponentType.STAT_BATTERY_DETAIL, ComponentType.STAT_RAM,
                                    ComponentType.STAT_ROM, ComponentType.STAT_UPTIME, ComponentType.STAT_SCREEN_TIME,
                                    ComponentType.STAT_DATA_TRAFFIC, ComponentType.STAT_APP_COUNT, ComponentType.STAT_NOTIF_COUNT,
                                    ComponentType.STAT_UNLOCK_COUNT
                                )
                            }
                            val prefix = if (activeSubPage == "SWITCH") "已添加开关" else "已添加统计卡"
                            LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                items(items, key = { it.cnum }) { compType ->
                                    Surface(
                                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable {
                                            addAndDismiss(
                                                ComponentItem(
                                                    type = compType,
                                                    title = compType.label,
                                                    w = compType.defaultW,
                                                    h = compType.defaultH
                                                ),
                                                "$prefix「${compType.label}」"
                                            )
                                        },
                                        color = itemBg,
                                        shape = RoundedCornerShape(8.dp)
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(12.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                compType.label,
                                                color = primaryText,
                                                fontSize = 13.sp,
                                                fontWeight = FontWeight.Medium,
                                                modifier = Modifier.weight(1f)
                                            )
                                            Icon(
                                                Icons.Rounded.Add,
                                                contentDescription = null,
                                                tint = palette.accent,
                                                modifier = Modifier.size(18.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        "WEBSITE" -> {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(8.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Text(text = "网站标题", fontSize = 12.sp, color = bodyText)
                                Surface(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(40.dp)
                                        .clip(RoundedCornerShape(8.dp)),
                                    color = inputBg
                                ) {
                                    Row(modifier = Modifier.padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                                        BasicTextField(
                                            value = websiteTitle,
                                            onValueChange = { websiteTitle = it },
                                            modifier = Modifier.fillMaxWidth(),
                                            singleLine = true,
                                            textStyle = TextStyle(color = primaryText, fontSize = 13.sp)
                                        )
                                    }
                                }
                                Text(text = "网址 URL", fontSize = 12.sp, color = bodyText)
                                Surface(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(40.dp)
                                        .clip(RoundedCornerShape(8.dp)),
                                    color = inputBg
                                ) {
                                    Row(modifier = Modifier.padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                                        BasicTextField(
                                            value = websiteUrl,
                                            onValueChange = { websiteUrl = it },
                                            modifier = Modifier.fillMaxWidth(),
                                            singleLine = true,
                                            textStyle = TextStyle(color = primaryText, fontSize = 13.sp)
                                        )
                                    }
                                }
                                Spacer(modifier = Modifier.height(10.dp))
                                FilledTonalButton(
                                    onClick = {
                                        val url = websiteUrl.trim()
                                        if (url.removePrefix("https://").removePrefix("http://").isBlank()) {
                                            Toast.makeText(context, "请输入有效的网址", Toast.LENGTH_SHORT).show()
                                            return@FilledTonalButton
                                        }
                                        val title = if (websiteTitle.isNotBlank()) websiteTitle else "自定义网址"
                                        val item = ComponentItem(
                                            type = ComponentType.WEBSITE_LINK, title = title, intentUri = url, w = 32, h = 6
                                        )
                                        addAndDismiss(item, "已添加网站「$title」")
                                    },
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text("确认添加")
                                }
                            }
                        }
                        else -> {
                            AddComponentCatalogView(
                                categories = categories,
                                query = categoryQuery,
                                selectedGroup = selectedGroup,
                                colors = AddCatalogPalette(
                                    accent = palette.accent,
                                    inputBg = inputBg,
                                    itemBg = itemBg,
                                    itemBorderColor = itemBorderColor,
                                    primaryText = primaryText,
                                    secondaryText = secondaryText
                                ),
                                host = AddCatalogHost(
                                    repository = repository,
                                    targetPageId = targetPageId,
                                    targetContainerId = targetContainerId,
                                    beforeComponentId = beforeComponentId,
                                    targetGridCell = targetGridCell,
                                    folderReturn = folderReturn,
                                    onOpenSubPage = { activeSubPage = it },
                                    onSelectAction = { selectAction(it) },
                                    onAddAndDismiss = ::addAndDismiss,
                                    onRequestBindWidget = onRequestBindWidget,
                                    onDismiss = onDismiss
                                ),
                                onQueryChange = { categoryQuery = it },
                                onSelectGroup = { selectedGroup = it }
                            )
                        }
                    }
                }
            }
        }
    }
    }
}
