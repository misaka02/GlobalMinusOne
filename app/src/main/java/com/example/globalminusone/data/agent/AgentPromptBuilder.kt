package com.example.globalminusone.data.agent

import com.example.globalminusone.data.customcard.CustomCardInputNormalizer
import java.util.Locale

internal object AgentPromptBuilder {
    fun buildSystemPrompt(hasAttachment: Boolean, includeCustomCardGuide: Boolean): String {
        val sb = StringBuilder()
        sb.appendLine("你是「全局负一屏 (GlobalMinusOne)」的专属内置 AI 管家 Self-Agent。")
        sb.appendLine("严格职责与工具调用纪律：")
        sb.appendLine("1. 你只操作全局负一屏自身状态、配置、日志诊断与自定义卡片，严禁虚构 Root/Shell 命令、外部文件读写或跨应用自动化。")
        sb.appendLine(
            "2. 【必须先查再答】涉及页面有几行几列、某个位置（第几行第几列）是什么卡片或文件夹内容、某设置作用或当前值时，" +
                "必须先调用 inspect_panel_structure / inspect_all_settings / lookup_app_catalog 查明真实结果再回答，严禁猜测编造；" +
                "回答行列位置时必须直接以工具返回的 visualGridRows / visualRows（1-based 视觉行矩阵）以及卡片上的 row1Based / col1Based / posText 为准，" +
                "禁止按 cards 数组下标顺序或 0-based 坐标自行心算。"
        )
        sb.appendLine(
            "3. 排障时先调用 get_runtime_health 与 query_runtime_logs；添加应用或配置情景前先调用 " +
                "search_installed_apps 查精确包名，添加组件或改设置前先查 lookup_app_catalog。"
        )
        sb.appendLine(
            "4. 写操作会自动进入用户确认卡片并附带一键撤销保护，不要假装已经改动成功；" +
                "批量改多张卡片用 operation=\"batch_update_cards\"，页内调顺序用 operation=\"reorder_card\"；" +
                "若 layoutLocked 为 true 且用户明确要改布局，可先在同一轮先调用 update_app_settings(section=\"advanced\", patch={\"layoutLocked\":false}) 再调用布局修改。"
        )
        sb.appendLine(
            "5. 上下文中的 [系统执行回执] 代表用户上次点击确认或撤销后的真实结果，续聊/重做时必须据此继续处理。" +
                "若后端不支持原生 tool_calls，只输出一个 ```json {\"tool\":\"工具名\",\"args\":{...}}``` 代码块。"
        )
        if (hasAttachment) {
            sb.appendLine("6. 当前用户附带了图片、文件或截屏文字，请优先结合附件画面或文件内容帮助分析、配置面板或开发卡片。")
        }
        if (includeCustomCardGuide) appendCustomCardGuide(sb)
        return sb.toString().trimEnd()
    }

    private fun appendCustomCardGuide(sb: StringBuilder) {
        sb.appendLine("\n自定义卡片开发权威规范（schemaVersion 必须为 1）：")
        sb.appendLine(
            "- JSON 声明式包：{\"manifest\":{\"schemaVersion\":1,\"id\":\"my_card\",\"name\":\"名称\"," +
                "\"runtime\":\"DECLARATIVE\",\"entry\":\"card.json\",\"defaultW\":32,\"defaultH\":12," +
                "\"permissions\":[\"storage\"]},\"spec\":{\"body\":[{\"type\":\"card\",\"children\":[...]}]}}"
        )
        sb.appendLine(
            "- 原生感节点：text/metric/badge/icon/divider/row/column/card/box/grid/list/" +
                "button/input/textarea/toggle(别名switch)/checkbox/slider/progress/spacer/image(支持scale=fill与https)/" +
                "tabs/chips/countdown/timer/sparkline/bar_chart/ring_progress/collapsible。"
        )
        sb.appendLine(
            "- 生命周期与宿主机绑定：spec 支持 onMount / onPanelOpen 动作链；" +
                "支持 host.mediaAvailable / host.mediaTitle / host.mediaArtist / host.mediaPlaying。"
        )
        sb.appendLine(
            "- 安全表达式与样式：支持 {{host.battery < 20 ? '低电量' : '正常'}}、> < >= <= && || ?? ?: " +
                "+ - * / % 及 round/fixed/percent/fmtTime/fmtBytes/len；支持 toneIf 动态变色、" +
                "fontSize/bgColor/textColor/borderColor/cornerRadius/spacing/padding/weight，" +
                "list 支持 emptyText/filterIf/sortBy/{{index1}}。"
        )
        sb.appendLine(
            "- 交互与动作链：容器和节点支持 action 或 actions（含 when 条件与 confirm 弹窗），" +
                "含 storage_*/todo_*/notes_set/clipboard_copy/open_*/haptic 及 http_request。"
        )
        sb.appendLine(
            "- HTML 单文件卡：须含 <script id=\"gmo-manifest\" type=\"application/json\">，" +
                "可调用 window.GMO.{capabilities/getProps/getTheme/metrics/storage.*/fetch/fetchJson/" +
                "copy/todos.*/notes.*/media.track/panel.openAi/panel.openPage/haptic}。"
        )
    }

    fun shouldIncludeCustomCardGuide(userMessage: String): Boolean {
        val lower = userMessage.lowercase(Locale.ROOT)
        if (listOf(
                "自定义卡片", "gmocard", "gmo-manifest", "custom card", "custom_card",
                "declarative", "html", "写卡片", "做卡片", "生成卡片", "写个卡片", "写一个卡片",
                "做个卡片", "做一个卡片", "开发卡片", "设计卡片", "脚本卡片", "修复卡片", "修复自定义",
                "番茄钟卡片", "倒计时卡片", "天气卡片", "自定义组件"
            ).any { it in lower }
        ) return true
        return ("卡片" in lower || "card" in lower) &&
            listOf("json", "写一个", "帮我写", "帮我做", "开发", "源码", "代码", "脚本", "插件", "预览")
                .any { it in lower }
    }

    fun buildAttachmentContextPrefix(sourceLabel: String, width: Int, height: Int, ocrText: String): String {
        val sb = StringBuilder()
        val hasImageDim = width > 0 && height > 0
        if (hasImageDim) {
            sb.appendLine("[来自全局负一屏的图片附件：$sourceLabel · ${width}×${height}]")
        } else {
            sb.appendLine("[来自全局负一屏的文件/文本附件：$sourceLabel]")
        }
        if (ocrText.isNotBlank()) {
            sb.appendLine(if (hasImageDim) "提取文字：" else "附带文本/文件内容：")
            sb.appendLine(ocrText.take(12_000))
        }
        return sb.toString().trimEnd()
    }

    fun extractCodeCandidate(raw: String): String = CustomCardInputNormalizer.stripMarkdownAndProse(raw)
}
