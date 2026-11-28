package com.example.globalminusone.data.policy

import com.example.globalminusone.data.QuickActionItem

/** Extended system settings & common app deep links offered in AddComponent shortcut picker. */
internal val EXTRA_DEEP_LINK_SHORTCUTS: List<QuickActionItem> = listOf(
    QuickActionItem(
        id = "sc_sys_wifi",
        title = "Wi-Fi 设置",
        subtitle = "无线网络直达",
        iconName = "wifi",
        colorHex = "#1E88E5",
        intentUri = "action:android.settings.WIFI_SETTINGS"
    ),
    QuickActionItem(
        id = "sc_sys_bluetooth",
        title = "蓝牙设置",
        subtitle = "蓝牙连接管理",
        iconName = "bluetooth",
        colorHex = "#3949AB",
        intentUri = "action:android.settings.BLUETOOTH_SETTINGS"
    ),
    QuickActionItem(
        id = "sc_sys_display",
        title = "显示与亮度",
        subtitle = "屏幕显示设置",
        iconName = "brightness",
        colorHex = "#FB8C00",
        intentUri = "action:android.settings.DISPLAY_SETTINGS"
    ),
    QuickActionItem(
        id = "sc_sys_battery",
        title = "电池与耗电",
        subtitle = "电量详情页面",
        iconName = "battery_full",
        colorHex = "#43A047",
        intentUri = "action:android.intent.action.POWER_USAGE_SUMMARY"
    ),
    QuickActionItem(
        id = "sc_sys_apps",
        title = "应用管理",
        subtitle = "系统应用列表",
        iconName = "apps",
        colorHex = "#546E7A",
        intentUri = "action:android.settings.APPLICATION_SETTINGS"
    ),
    QuickActionItem(
        id = "sc_sys_dev",
        title = "开发者选项",
        subtitle = "调试与系统选项",
        iconName = "bolt",
        colorHex = "#8E24AA",
        intentUri = "action:android.settings.APPLICATION_DEVELOPMENT_SETTINGS"
    ),
    QuickActionItem(
        id = "sc_sys_accessibility",
        title = "无障碍服务",
        subtitle = "辅助功能直达",
        iconName = "settings",
        colorHex = "#00897B",
        intentUri = "action:android.settings.ACCESSIBILITY_SETTINGS"
    ),
    QuickActionItem(
        id = "sc_sys_storage",
        title = "存储空间",
        subtitle = "设备存储详情",
        iconName = "storage",
        colorHex = "#6D4C41",
        intentUri = "action:android.settings.INTERNAL_STORAGE_SETTINGS"
    ),
    QuickActionItem(
        id = "sc_bili_search",
        title = "哔哩哔哩搜索",
        subtitle = "B站内容直搜",
        iconName = "search",
        colorHex = "#FB7299",
        intentUri = "bilibili://search",
        packageName = "tv.danmaku.bili"
    ),
    QuickActionItem(
        id = "sc_amap_search",
        title = "高德地图搜索",
        subtitle = "地点路线直搜",
        iconName = "explore",
        colorHex = "#0091FF",
        intentUri = "amapuri://search/general",
        packageName = "com.autonavi.minimap"
    ),
    QuickActionItem(
        id = "sc_zhihu_search",
        title = "知乎搜索",
        subtitle = "问答检索直达",
        iconName = "search",
        colorHex = "#0066FF",
        intentUri = "zhihu://search",
        packageName = "com.zhihu.android"
    ),
    QuickActionItem(
        id = "sc_xhs_search",
        title = "小红书搜索",
        subtitle = "笔记搜索直达",
        iconName = "search",
        colorHex = "#FF2442",
        intentUri = "xhsdiscover://search/result",
        packageName = "com.xingin.xhs"
    ),
    QuickActionItem(
        id = "sc_qq_scan",
        title = "QQ 扫一扫",
        subtitle = "扫码直达",
        iconName = "qr_code_scanner",
        colorHex = "#12B7F5",
        intentUri = "mqqapi://qrcode/scan_qrcode",
        packageName = "com.tencent.mobileqq"
    )
)

internal val ALL_PRESET_SHORTCUTS: List<QuickActionItem>
    get() = DefaultPresets.builtInShortcuts + EXTRA_DEEP_LINK_SHORTCUTS
