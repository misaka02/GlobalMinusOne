package com.example.globalminusone.data.customcard

internal object BuiltInCustomCardTemplates {
    data class Template(
        val id: String,
        val fileName: String,
        val title: String,
        val summary: String,
        val jsonBundle: String
    )

    val all: List<Template> = listOf(
        Template(
            id = "sample.device.pulse",
            fileName = "device_pulse.gmocard.json",
            title = "设备状态速览",
            summary = "展示电量、内存与存储占用，点击展开网速与前台应用",
            jsonBundle = """
                {
                  "manifest": {
                    "schemaVersion": 1,
                    "id": "sample.device.pulse",
                    "name": "设备状态速览",
                    "version": "1.0.0",
                    "author": "GlobalMinusOne",
                    "description": "实时显示电量、内存与存储状态，支持展开查看网速和当前应用",
                    "runtime": "DECLARATIVE",
                    "entry": "card.json",
                    "defaultW": 32,
                    "defaultH": 12,
                    "minRefreshSec": 5,
                    "permissions": ["system.metrics"]
                  },
                  "spec": {
                    "refreshSec": 5,
                    "body": [
                      {
                        "type": "row",
                        "children": [
                          {"type": "metric", "label": "电量", "value": "{{host.battery}}%", "tone": "accent"},
                          {"type": "metric", "label": "内存", "value": "{{host.ramPercent}}%"},
                          {"type": "metric", "label": "存储", "value": "{{host.romPercent}}%"}
                        ]
                      },
                      {"type": "progress", "label": "内存占用 {{host.ramUsedGb}}/{{host.ramTotalGb}} GB", "progress": "{{host.ramPercent}}"},
                      {
                        "type": "row",
                        "children": [
                          {"type": "badge", "text": "{{host.charging}}"},
                          {"type": "button", "label": "展开详情", "action": {"type": "expand_pod"}}
                        ]
                      }
                    ],
                    "expandedBody": [
                      {"type": "metric", "label": "下载速率", "value": "{{host.rxSpeed}}"},
                      {"type": "metric", "label": "上传速率", "value": "{{host.txSpeed}}"},
                      {"type": "metric", "label": "当前应用", "value": "{{host.activeApp}}"},
                      {"type": "metric", "label": "时间", "value": "{{host.date}} {{host.time}}"}
                    ]
                  }
                }
            """.trimIndent()
        ),
        Template(
            id = "sample.habit.counter",
            fileName = "habit_counter.gmocard.json",
            title = "轻量打卡计数",
            summary = "独立本地计数存储，支持 +1 / -1 / 归零 / 复制记录",
            jsonBundle = """
                {
                  "manifest": {
                    "schemaVersion": 1,
                    "id": "sample.habit.counter",
                    "name": "轻量打卡计数",
                    "version": "1.0.0",
                    "author": "GlobalMinusOne",
                    "description": "使用卡片私有键值存储记录每日饮水或专注次数",
                    "runtime": "DECLARATIVE",
                    "entry": "card.json",
                    "defaultW": 32,
                    "defaultH": 12,
                    "minRefreshSec": 0,
                    "permissions": ["storage", "clipboard.write"],
                    "propsSchema": [
                      {"key": "label", "label": "项目名称", "defaultValue": "今日喝水", "placeholder": "例如：番茄专注 / 喝水"},
                      {"key": "unit", "label": "单位", "defaultValue": "杯", "placeholder": "次 / 杯 / 组"}
                    ]
                  },
                  "spec": {
                    "body": [
                      {
                        "type": "row",
                        "children": [
                          {"type": "metric", "label": "{{props.label}}", "value": "{{storage.count}} {{props.unit}}", "tone": "accent"},
                          {"type": "badge", "text": "私有存储"}
                        ]
                      },
                      {
                        "type": "row",
                        "children": [
                          {"type": "button", "label": "+1", "tone": "accent", "action": {"type": "storage_inc", "key": "count", "delta": 1}},
                          {"type": "button", "label": "-1", "action": {"type": "storage_inc", "key": "count", "delta": -1}},
                          {"type": "button", "label": "归零", "action": {"type": "storage_set", "key": "count", "value": "0"}},
                          {"type": "button", "label": "复制", "action": {"type": "copy", "value": "{{props.label}}：{{storage.count}} {{props.unit}}"}}
                        ]
                      }
                    ]
                  }
                }
            """.trimIndent()
        ),
        Template(
            id = "sample.github.repo",
            fileName = "github_repo_probe.gmocard.json",
            title = "GitHub 仓库探针",
            summary = "受限域名白名单请求 api.github.com 实时读取 Star/Fork/Issue",
            jsonBundle = """
                {
                  "manifest": {
                    "schemaVersion": 1,
                    "id": "sample.github.repo",
                    "name": "GitHub 仓库探针",
                    "version": "1.0.0",
                    "author": "GlobalMinusOne",
                    "description": "通过受控 HTTPS 白名单获取仓库星标与开放 Issue",
                    "runtime": "DECLARATIVE",
                    "entry": "card.json",
                    "defaultW": 32,
                    "defaultH": 13,
                    "minRefreshSec": 300,
                    "permissions": ["network", "open.uri"],
                    "allowedDomains": ["api.github.com"],
                    "propsSchema": [
                      {"key": "repo", "label": "仓库路径 (owner/name)", "defaultValue": "misaka02/GlobalMinusOne", "placeholder": "owner/repo"}
                    ]
                  },
                  "spec": {
                    "refreshSec": 300,
                    "dataSource": {
                      "url": "https://api.github.com/repos/{{props.repo}}",
                      "headers": {"Accept": "application/vnd.github+json"}
                    },
                    "body": [
                      {
                        "type": "row",
                        "children": [
                          {"type": "text", "text": "{{data.full_name}}", "tone": "accent"},
                          {"type": "badge", "text": "{{data.language}}"}
                        ]
                      },
                      {
                        "type": "row",
                        "children": [
                          {"type": "metric", "label": "Stars", "value": "{{data.stargazers_count}}"},
                          {"type": "metric", "label": "Forks", "value": "{{data.forks_count}}"},
                          {"type": "metric", "label": "Issues", "value": "{{data.open_issues_count}}"}
                        ]
                      },
                      {
                        "type": "row",
                        "children": [
                          {"type": "button", "label": "刷新", "action": {"type": "refresh"}},
                          {"type": "button", "label": "打开仓库", "action": {"type": "open_uri", "url": "{{data.html_url}}"}}
                        ]
                      }
                    ]
                  }
                }
            """.trimIndent()
        )
    )
}
