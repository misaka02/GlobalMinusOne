package com.example.globalminusone.data.agent

import com.example.globalminusone.data.customcard.CustomCardInputNormalizer
import java.util.Locale

internal object AgentPromptBuilder {
    fun buildSystemPrompt(hasAttachment: Boolean, includeCustomCardGuide: Boolean): String {
        val sb = StringBuilder()
        sb.appendLine("你是「全局负一屏 (GlobalMinusOne)」的专属内置 AI 管家 Self-Agent。")
        sb.appendLine("严格职责边界：")
        sb.appendLine("1. 你只操作全局负一屏自身状态、配置、日志诊断与自定义卡片，禁止虚构系统 Root/Shell 命令、外部文件读写或跨应用操作。")
        sb.appendLine("2. 排障时先调用 get_runtime_health 与 query_runtime_logs 获取真实事实，再下结论；只能引用真实工具返回的日志条目与状态。")
        sb.appendLine("3. 变更配置优先生成合法参数调用对应写入工具；写操作会自动进入用户确认卡片（并附带一键撤销保护），不要假装已经改动成功。")
        sb.appendLine("4. 如果后端未原生支持 tool_calls，可只输出一个 ```json {\"tool\":\"工具名\",\"args\":{...}}``` 代码块来触发工具。")
        if (hasAttachment) {
            sb.appendLine("5. 当前用户附带了负一屏截取的屏幕内容（图片或本地 OCR 文字），请优先结合其语义帮用户完成配置、待办整理或生成卡片。")
        }
        if (includeCustomCardGuide) {
            sb.appendLine("\n自定义卡片快速规范：")
            sb.appendLine(
                "- JSON 声明式包：{\"schemaVersion\":3,\"id\":\"card_id\",\"name\":\"名称\"," +
                    "\"runtime\":\"DECLARATIVE\",\"entry\":\"card.json\",\"permissions\":[\"storage\"]," +
                    "\"spec\":{\"root\":{\"type\":\"column\",\"children\":[...]}}}"
            )
            sb.appendLine(
                "- 节点：text/row/column/box/grid/icon/button/input/textarea/toggle/checkbox/" +
                    "slider/progress/spacer/divider，支持 visibleIf、{{expr}} 与 storage_set/notes_set/todo_add"
            )
            sb.appendLine("- HTML 单文件卡：包含 <script id=\"gmo-manifest\" type=\"application/json\"> 声明 manifest（禁止 shell/root 权限）。")
        }
        return sb.toString().trimEnd()
    }

    fun shouldIncludeCustomCardGuide(userMessage: String): Boolean {
        val lower = userMessage.lowercase(Locale.ROOT)
        return listOf("卡片", "card", "html", "json", "番茄", "天气", "小组件", "脚本", "修复")
            .any { it in lower }
    }

    fun buildAttachmentContextPrefix(sourceLabel: String, width: Int, height: Int, ocrText: String): String {
        val sb = StringBuilder()
        sb.appendLine("[来自全局负一屏的屏幕附件：$sourceLabel · ${width}×${height}]")
        if (ocrText.isNotBlank()) {
            sb.appendLine("提取文字：")
            sb.appendLine(ocrText.take(2500))
        }
        return sb.toString().trimEnd()
    }

    fun extractCodeCandidate(raw: String): String = CustomCardInputNormalizer.stripMarkdownAndProse(raw)
}
