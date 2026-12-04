package com.example.globalminusone.data.customcard

import java.util.Locale

internal object DeclarativeSpecValidator {
    const val MAX_TOTAL_NODES = 80
    const val MAX_TREE_DEPTH = 6
    const val MAX_CHILDREN_PER_NODE = 32
    const val MAX_ACTION_CHAIN = 16
    private val TEMPLATE_EXPR_REGEX = Regex("\\{\\{(.*?)\\}\\}")

    val ALLOWED_NODE_TYPES: Set<String> = setOf(
        "text", "metric", "badge", "icon", "divider",
        "row", "column", "card", "box", "grid", "list", "collapsible",
        "button", "input", "textarea", "toggle", "switch", "checkbox", "slider",
        "progress", "spacer", "image", "tabs", "chips",
        "countdown", "timer", "sparkline", "bar_chart", "ring_progress"
    )

    fun validate(spec: DeclarativeCardSpec) {
        require(spec.body.isNotEmpty()) { "声明式卡片 body 不能为空" }
        var totalNodes = 0
        fun visit(node: DeclarativeNode, depth: Int, path: String) {
            val kind = node.type.trim().lowercase(Locale.ROOT)
            require(kind in ALLOWED_NODE_TYPES) { "$path 不支持的节点类型 '${node.type}'" }
            require(depth <= MAX_TREE_DEPTH) { "$path 嵌套层级超过 $MAX_TREE_DEPTH 层上限" }
            totalNodes++
            require(totalNodes <= MAX_TOTAL_NODES) { "声明式布局节点总数超过 $MAX_TOTAL_NODES 个上限" }
            require(node.children.size <= MAX_CHILDREN_PER_NODE) { "$path 子节点超过 $MAX_CHILDREN_PER_NODE 个上限" }
            require(node.actions.size <= MAX_ACTION_CHAIN) { "$path.actions 动作链超过 $MAX_ACTION_CHAIN 个上限" }
            require(node.maxItems in 1..50) { "$path.maxItems 必须在 1..50 之间" }
            require(node.columns in 1..6) { "$path.columns 必须在 1..6 之间" }
            require(node.max >= node.min) { "$path slider 的 max 不能小于 min" }
            validateNodeExpressions(node, path)
            node.itemTemplate?.let { visit(it, depth + 1, "$path.itemTemplate") }
            node.children.forEachIndexed { idx, child -> visit(child, depth + 1, "$path.children[$idx]") }
        }
        spec.body.forEachIndexed { idx, n -> visit(n, 1, "body[$idx]") }
        spec.expandedBody.forEachIndexed { idx, n -> visit(n, 1, "expandedBody[$idx]") }
        validateLifecycleActions(spec.onMount, "onMount")
        validateLifecycleActions(spec.onPanelOpen, "onPanelOpen")
    }

    private fun validateLifecycleActions(actions: List<DeclarativeAction>, fieldName: String) {
        require(actions.size <= MAX_ACTION_CHAIN) { "$fieldName 动作链超过 $MAX_ACTION_CHAIN 个上限" }
        actions.forEachIndexed { idx, act -> checkExpr(act.whenExpr, "$fieldName[$idx].when") }
    }

    private fun validateNodeExpressions(node: DeclarativeNode, path: String) {
        checkExpr(node.visibleIf, "$path.visibleIf")
        checkExpr(node.filterIf, "$path.filterIf")
        checkExpr(node.progress, "$path.progress")
        checkTemplateExprs(node.text, "$path.text")
        checkTemplateExprs(node.value, "$path.value")
        checkTemplateExprs(node.label, "$path.label")
        node.toneIf.forEachIndexed { i, rule -> checkExpr(rule.condition, "$path.toneIf[$i].if") }
        node.action?.let { checkExpr(it.whenExpr, "$path.action.when") }
        node.actions.forEachIndexed { i, act -> checkExpr(act.whenExpr, "$path.actions[$i].when") }
    }

    private fun checkExpr(expr: String, fieldPath: String) {
        if (expr.isBlank()) return
        val err = DeclarativeExpressionEngine.validateExpression(expr)
        require(err == null) { "$fieldPath 表达式无效：$err" }
    }

    private fun checkTemplateExprs(template: String, fieldPath: String) {
        if (!template.contains("{{")) return
        TEMPLATE_EXPR_REGEX.findAll(template).forEach { m ->
            val err = DeclarativeExpressionEngine.validateExpression(m.groupValues[1])
            require(err == null) { "$fieldPath 模板表达式 '{{${m.groupValues[1]}}}' 无效：$err" }
        }
    }
}
