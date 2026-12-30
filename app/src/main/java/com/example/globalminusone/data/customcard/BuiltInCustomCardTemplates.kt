package com.example.globalminusone.data.customcard

internal fun loadBundledCustomCardTemplate(fileName: String): String {
    val stream = BuiltInCustomCardTemplates::class.java.classLoader
        ?.getResourceAsStream("gmo_templates/$fileName")
        ?: error("Missing bundled template resource: $fileName")
    return stream.bufferedReader(Charsets.UTF_8).use { it.readText() }
}

internal object BuiltInCustomCardTemplates {
    data class Template(
        val id: String,
        val fileName: String,
        val title: String,
        val summary: String,
        val rawContent: String
    )

    internal fun loadBundledTemplate(fileName: String): String = loadBundledCustomCardTemplate(fileName)

    val declarative: List<Template> = listOf(
        Template(
            id = "sample.device.pulse",
            fileName = "device_pulse.gmocard.json",
            title = "设备状态速览",
            summary = "展示电量、内存与存储占用，点击展开网速与前台应用",
            rawContent = BuiltInCustomCardTemplates.loadBundledTemplate("device_pulse.gmocard.json")
        ),
        Template(
            id = "sample.habit.counter",
            fileName = "habit_counter.gmocard.json",
            title = "轻量打卡计数",
            summary = "独立本地计数存储，支持 +1 / -1 / 归零 / 复制记录",
            rawContent = BuiltInCustomCardTemplates.loadBundledTemplate("habit_counter.gmocard.json")
        ),
        Template(
            id = "sample.github.repo",
            fileName = "github_repo_probe.gmocard.json",
            title = "GitHub 仓库探针",
            summary = "受限域名白名单请求 api.github.com 实时读取 Star/Fork/Issue",
            rawContent = BuiltInCustomCardTemplates.loadBundledTemplate("github_repo_probe.gmocard.json")
        )
    )

    val web: List<Template> = listOf(
        Template(
            id = "sample.web.pomodoro",
            fileName = "pomodoro.html",
            title = "番茄专注计时（HTML）",
            summary = "SVG 进度环专注计时，支持持久化今日完成次数与一键复制总结",
            rawContent = BuiltInCustomCardTemplates.loadBundledTemplate("pomodoro.html")
        ),
        Template(
            id = "sample.web.converter",
            fileName = "unit_converter.html",
            title = "随手换算工具（HTML）",
            summary = "支持长度/温度/数据单位/HEX↔RGB 互转，展开大窗支持输入法",
            rawContent = BuiltInCustomCardTemplates.loadBundledTemplate("unit_converter.html")
        )
    )

    val all: List<Template> = declarative + web
    val extendedAll: List<Template> by lazy { declarative + BuiltInRichCardTemplates.declarative + web }
}
