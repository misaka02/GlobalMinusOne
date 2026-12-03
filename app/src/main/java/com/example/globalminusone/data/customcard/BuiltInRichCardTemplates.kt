package com.example.globalminusone.data.customcard

internal object BuiltInRichCardTemplates {
    val declarative: List<BuiltInCustomCardTemplates.Template> = listOf(
        BuiltInCustomCardTemplates.Template(
            id = "sample.system.dashboard",
            fileName = "system_dashboard.gmocard.json",
            title = "设备健康仪表盘",
            summary = "展示数值比较动态着色、迷你折线/柱图与顺序动作链",
            rawContent = """
                {
                  "manifest": {
                    "schemaVersion": 1,
                    "id": "sample.system.dashboard",
                    "name": "设备健康仪表盘",
                    "version": "2.0.0",
                    "author": "GlobalMinusOne",
                    "description": "演示 toneIf 数值比较动态告警、sparkline/bar_chart 图表与动作链",
                    "runtime": "DECLARATIVE",
                    "entry": "card.json",
                    "defaultW": 32,
                    "defaultH": 18,
                    "permissions": ["system.metrics", "storage", "clipboard.write"],
                    "props": [
                      { "key": "warnBat", "label": "低电量阈值(%)", "defaultValue": "25" },
                      { "key": "series", "label": "趋势样本", "defaultValue": "[62,58,74,69,81,76,88]" }
                    ]
                  },
                  "spec": {
                    "refreshSec": 15,
                    "body": [
                      {
                        "type": "row",
                        "justify": "between",
                        "children": [
                          { "type": "text", "text": "{{host.deviceModel}} · {{host.time}}", "fontSize": 12, "tone": "muted", "weight": 1 },
                          {
                            "type": "badge",
                            "text": "{{num(host.batteryPct) <= num(props.warnBat) ? '低电量' : (num(host.batteryTempC) >= 40 ? '偏热' : '状态正常')}}",
                            "tone": "accent",
                            "toneIf": [
                              { "if": "num(host.batteryPct) <= num(props.warnBat)", "tone": "danger" },
                              { "if": "num(host.batteryTempC) >= 40", "tone": "warn" }
                            ]
                          }
                        ]
                      },
                      {
                        "type": "row",
                        "spacing": 8,
                        "children": [
                          {
                            "type": "card",
                            "weight": 1,
                            "padding": 8,
                            "children": [
                              { "type": "metric", "label": "电量 / 温度", "value": "{{host.batteryPct}}% · {{round(num(host.batteryTempC), 1)}}°C", "tone": "accent" },
                              { "type": "progress", "progress": "{{num(host.batteryPct)}}", "tone": "accent", "toneIf": [{ "if": "num(host.batteryPct) <= num(props.warnBat)", "tone": "danger" }] }
                            ]
                          },
                          {
                            "type": "card",
                            "weight": 1,
                            "padding": 8,
                            "children": [
                              { "type": "metric", "label": "内存 / 存储", "value": "{{host.ramFreeMb}}MB / {{host.storageFreeGb}}GB" },
                              { "type": "sparkline", "values": "{{props.series}}", "tone": "accent", "height": 28 }
                            ]
                          }
                        ]
                      },
                      { "type": "bar_chart", "values": "{{props.series}}", "height": 28, "tone": "success" },
                      {
                        "type": "row",
                        "spacing": 6,
                        "children": [
                          {
                            "type": "button",
                            "label": "记录采样({{storage.samples || 0}})",
                            "weight": 1,
                            "actions": [
                              { "type": "haptic" },
                              { "type": "storage_inc", "key": "samples", "delta": 1 },
                              { "type": "copy", "value": "{{host.deviceModel}} {{host.batteryPct}}% {{round(num(host.batteryTempC), 1)}}C" },
                              { "type": "toast", "message": "已采样并复制设备状态" }
                            ]
                          },
                          {
                            "type": "button",
                            "label": "问 AI 诊断",
                            "tone": "accent",
                            "action": { "type": "open_ai", "message": "帮我分析当前设备状态并给出优化建议" }
                          }
                        ]
                      }
                    ]
                  }
                }
            """.trimIndent()
        ),
        BuiltInCustomCardTemplates.Template(
            id = "sample.focus.countdown",
            fileName = "focus_countdown.gmocard.json",
            title = "专注计时与日程倒数",
            summary = "内置 tabs 切换、ring_progress、timer 计时与 targetMs 倒数",
            rawContent = """
                {
                  "manifest": {
                    "schemaVersion": 1,
                    "id": "sample.focus.countdown",
                    "name": "专注计时与日程倒数",
                    "version": "1.0.0",
                    "author": "GlobalMinusOne",
                    "description": "演示 tabs、ring_progress、timer、countdown 与 collapsible 高级组件",
                    "runtime": "DECLARATIVE",
                    "entry": "card.json",
                    "defaultW": 32,
                    "defaultH": 16,
                    "permissions": ["storage"],
                    "props": [
                      { "key": "goalDate", "label": "目标日期(yyyy-MM-dd)", "defaultValue": "2027-01-01" },
                      { "key": "goalTitle", "label": "倒数标题", "defaultValue": "新年目标" }
                    ]
                  },
                  "spec": {
                    "refreshSec": 60,
                    "body": [
                      {
                        "type": "tabs",
                        "key": "tab",
                        "value": "countdown",
                        "options": [
                          { "label": "日程倒数", "value": "countdown" },
                          { "label": "正计时器", "value": "timer" }
                        ]
                      },
                      {
                        "type": "row",
                        "visibleIf": "(storage.tab || 'countdown') == 'countdown'",
                        "spacing": 10,
                        "children": [
                          {
                            "type": "ring_progress",
                            "progress": "{{clamp(365 - daysuntil(props.goalDate), 0, 365) / 3.65}}",
                            "label": "{{daysuntil(props.goalDate)}}天",
                            "tone": "accent",
                            "height": 54
                          },
                          {
                            "type": "column",
                            "weight": 1,
                            "children": [
                              { "type": "text", "text": "{{props.goalTitle}} ({{props.goalDate}})", "fontWeight": "bold", "fontSize": 13 },
                              { "type": "countdown", "targetMs": "{{props.goalDate}}", "label": "距离目标还有", "tone": "accent" }
                            ]
                          }
                        ]
                      },
                      {
                        "type": "column",
                        "visibleIf": "(storage.tab || '') == 'timer'",
                        "spacing": 6,
                        "children": [
                          { "type": "timer", "key": "focusStart", "label": "专注已进行", "tone": "success" },
                          {
                            "type": "row",
                            "spacing": 6,
                            "children": [
                              { "type": "button", "label": "开始计时", "weight": 1, "action": { "type": "storage_set", "key": "focusStart", "value": "{{nowms()}}" } },
                              { "type": "button", "label": "重置", "confirm": "确定清空当前专注计时吗？", "action": { "type": "storage_remove", "key": "focusStart" } }
                            ]
                          }
                        ]
                      }
                    ]
                  }
                }
            """.trimIndent()
        )
    )
}
