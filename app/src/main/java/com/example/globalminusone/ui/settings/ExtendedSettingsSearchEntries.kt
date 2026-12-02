package com.example.globalminusone.ui.settings

internal val extendedSettingsSearchEntries: List<SettingsSearchEntry> = listOf(
    SettingsSearchEntry(
        id = "tools_self_agent",
        title = "AI 管家与共享模型池",
        subtitle = "专属操作全局负一屏配置、自动生成/自修自定义卡片、联动区域截屏与随时切换模型",
        category = "AI 与诊断",
        targetScreen = "AI_AGENT",
        keywords = listOf("ai", "agent", "管家", "模型", "deepseek", "openai", "截屏", "ollama")
    ),
    SettingsSearchEntry(
        id = "tools_runtime_diagnostics",
        title = "运行监控与脱敏诊断日志",
        subtitle = "无需配置 AI 即可查看服务存活、权限、悬浮层回退、卡片报错、崩溃快照并复制脱敏报告",
        category = "AI 与诊断",
        targetScreen = "DIAGNOSTICS",
        targetGroup = "DIAGNOSTICS",
        keywords = listOf("诊断", "日志", "崩溃", "报错", "监控", "log", "crash")
    ),
    SettingsSearchEntry(
        id = "cfg_webdav_sync",
        title = "WebDAV 端到端加密同步",
        subtitle = "配置坚果云/NAS/WebDAV 地址与端到端加密口令，支持冲突检测与选择性恢复",
        category = "配置与帮助",
        targetScreen = "CONFIG",
        keywords = listOf("webdav", "同步", "云备份", "坚果云", "nas", "端到端加密")
    ),
    SettingsSearchEntry(
        id = "extend_custom_cards",
        title = "自定义卡片导入、管理与开发指南",
        subtitle = "导入 .gmocard.json / .html / .gmocard.zip 卡片或粘贴代码，查看 API 与 AI 提示词",
        category = "扩展设置",
        targetScreen = "CUSTOM_CARDS",
        targetGroup = "自定义卡片",
        keywords = listOf("自定义卡片", "导入卡片", "卡片插件", "html", "json", "gmocard", "开发指南", "ai写卡", "custom card")
    ),
    SettingsSearchEntry(
        id = "extend_spotlight_prefix",
        title = "Spotlight 快搜自定义指令前缀与本地动作",
        subtitle = "管理如 b / gh / /shot / /ocr / /lock 等检索前缀与直达指令",
        category = "扩展设置",
        targetScreen = "EXTEND",
        keywords = listOf("spotlight", "快搜", "指令", "前缀", "斜杠", "算术", "shortcut")
    ),
    SettingsSearchEntry(
        id = "card_markdown_note",
        title = "Markdown 便签卡片与按日日记追加",
        subtitle = "绑定本地 .md 文件或目录按日自动建档、模板变量渲染与 4MB 上限保护",
        category = "扩展设置",
        targetScreen = "EXTEND",
        keywords = listOf("markdown", "md", "日记", "便签", "追加", "saf")
    ),
    SettingsSearchEntry(
        id = "card_transfer_stash",
        title = "跨应用中转暂存（文本即焚与过期清理）",
        subtitle = "剪贴板与识屏文字/文件暂存、文本阅后即焚、过期自动清理与跨应用拖拽",
        category = "扩展设置",
        targetScreen = "EXTEND",
        keywords = listOf("中转站", "暂存", "stash", "即焚", "拖拽", "剪贴板")
    ),
    SettingsSearchEntry(
        id = "card_media_pod",
        title = "媒体播控浮舱卡片",
        subtitle = "事件驱动播放状态、音量调节与输出路由快捷切换",
        category = "扩展设置",
        targetScreen = "EXTEND",
        keywords = listOf("媒体", "播控", "音乐", "音量", "路由", "浮舱")
    ),
    SettingsSearchEntry(
        id = "ball_mode_lock",
        title = "悬浮球极简防误触与位置锁定",
        subtitle = "独立设置悬浮球呼出侧、极简模式、长按移位锁与单手鼠标模式",
        category = "悬浮球设置",
        targetScreen = "SB_SETTINGS",
        keywords = listOf("悬浮球", "极简", "防误触", "锁定位置", "独立震动", "鼠标")
    ),
    SettingsSearchEntry(
        id = "panel_live_monitor",
        title = "实时活跃应用、Activity 与功耗网速监控",
        subtitle = "点击电量详情或网速卡片展开当前前台 Activity、实时功耗电流及上下行速率",
        category = "面板与卡片",
        targetScreen = "PERMISSIONS",
        keywords = listOf("监控", "活跃应用", "activity", "功耗", "网速", "电流", "实时")
    ),
    SettingsSearchEntry(
        id = "panel_usage_ranking",
        title = "应用使用排行与单应用 24 小时详情",
        subtitle = "点击“使用统计”卡片查看今日/近7日应用排行、启动次数与时段分布",
        category = "面板与卡片",
        targetScreen = "PERMISSIONS",
        keywords = listOf("使用排行", "使用统计", "应用详情", "屏幕时间", "usage")
    ),
    SettingsSearchEntry(
        id = "panel_standalone_subpanel",
        title = "独立文件管理与浏览器子面板",
        subtitle = "在子面板配置中将子面板设为独立文件管理或独立浏览器，支持与小窗互切",
        category = "外观与排版",
        targetScreen = "THEME",
        keywords = listOf("子面板", "独立浏览器", "独立文件管理", "文件管理", "subpanel")
    ),
    SettingsSearchEntry(
        id = "theme_material_you",
        title = "Material You 壁纸动态取色",
        subtitle = "Android 12+ 可在设置页配色中开启跟随壁纸提取主题色",
        category = "外观与排版",
        targetScreen = "THEME",
        targetGroup = "设置页面配色",
        keywords = listOf("material you", "动态取色", "壁纸取色", "配色", "dynamic color")
    )
)
