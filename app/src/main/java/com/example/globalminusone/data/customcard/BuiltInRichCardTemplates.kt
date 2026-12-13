package com.example.globalminusone.data.customcard

internal object BuiltInRichCardTemplates {
    val declarative: List<BuiltInCustomCardTemplates.Template> = listOf(
        BuiltInCustomCardTemplates.Template(
            id = "sample.system.dashboard",
            fileName = "system_dashboard.gmocard.json",
            title = "设备健康仪表盘",
            summary = "展示数值比较动态着色、迷你折线/柱图与顺序动作链",
            rawContent = BuiltInCustomCardTemplates.loadBundledTemplate("system_dashboard.gmocard.json")
        ),
        BuiltInCustomCardTemplates.Template(
            id = "sample.focus.countdown",
            fileName = "focus_countdown.gmocard.json",
            title = "专注计时与日程倒数",
            summary = "内置 tabs 切换、ring_progress、timer 计时与 targetMs 倒数",
            rawContent = BuiltInCustomCardTemplates.loadBundledTemplate("focus_countdown.gmocard.json")
        )
    )
}
