package com.example.globalminusone.data.policy

import com.example.globalminusone.data.GlobalMinusOneState
import com.example.globalminusone.data.ScenarioModeItem
import kotlinx.serialization.Serializable

/** Optional system context condition attached to a [ScenarioModeItem]. */
@Serializable
enum class ScenarioSystemCondition(val label: String) {
    ANY("任意状态"),
    CHARGING("充电时"),
    BLUETOOTH_AUDIO("连接蓝牙音频"),
    LANDSCAPE("横屏时"),
    NIGHT("夜间 (22:00-07:00)")
}

data class ScenarioRuntimeSignals(
    val foregroundPackage: String = "",
    val isCharging: Boolean = false,
    val isBluetoothAudioConnected: Boolean = false,
    val isLandscape: Boolean = false,
    val hourOfDay: Int = 12
)

/** Per-app foreground trigger mitigation to avoid accidental opens in full-screen games or readers. */
@Serializable
enum class ScenarioTriggerProtection(val label: String, val shortLabel: String) {
    NORMAL("正常触发", "正常"),
    SECOND_SLIDE("二次滑动确认", "二次滑"),
    NARROW_EDGE("收窄触发热区", "窄热区"),
    DISABLE_TRIGGER("临时隐藏触发区", "隐热区")
}

internal data class EffectiveScenarioTrigger(
    val forceSecondSlide: Boolean = false,
    val narrowEdgeWidth: Boolean = false,
    val hideTrigger: Boolean = false
)

internal fun matchesScenarioCondition(
    condition: ScenarioSystemCondition,
    signals: ScenarioRuntimeSignals
): Boolean = when (condition) {
    ScenarioSystemCondition.ANY -> true
    ScenarioSystemCondition.CHARGING -> signals.isCharging
    ScenarioSystemCondition.BLUETOOTH_AUDIO -> signals.isBluetoothAudioConnected
    ScenarioSystemCondition.LANDSCAPE -> signals.isLandscape
    ScenarioSystemCondition.NIGHT -> signals.hourOfDay >= 22 || signals.hourOfDay < 7
}

internal fun resolveMatchingScenarioRule(
    rules: List<ScenarioModeItem>,
    signals: ScenarioRuntimeSignals,
    predicate: (ScenarioModeItem) -> Boolean = { true }
): ScenarioModeItem? = rules
    .asSequence()
    .filter { it.enabled && predicate(it) && matchesScenarioRuleTarget(it, signals) }
    .maxByOrNull { scenarioRulePriority(it) }

private fun matchesScenarioRuleTarget(rule: ScenarioModeItem, signals: ScenarioRuntimeSignals): Boolean {
    if (!matchesScenarioCondition(rule.systemCondition, signals)) return false
    val pkg = rule.packageName.trim()
    val fg = signals.foregroundPackage.trim()
    return if (pkg.isEmpty() || pkg == "*") rule.systemCondition != ScenarioSystemCondition.ANY else pkg == fg
}

private fun scenarioRulePriority(rule: ScenarioModeItem): Int {
    val pkg = rule.packageName.trim()
    val appScore = if (pkg.isNotEmpty() && pkg != "*") 10 else 0
    val condScore = if (rule.systemCondition != ScenarioSystemCondition.ANY) 5 else 0
    return appScore + condScore
}

internal fun resolveScenarioTriggerProtection(
    state: GlobalMinusOneState,
    foregroundPackage: String,
    signals: ScenarioRuntimeSignals = ScenarioRuntimeSignals(foregroundPackage = foregroundPackage)
): EffectiveScenarioTrigger {
    val effectiveSignals = if (signals.foregroundPackage.isBlank()) signals.copy(foregroundPackage = foregroundPackage) else signals
    val rule = resolveMatchingScenarioRule(state.advancedConfig.scenarioModes, effectiveSignals) ?: return EffectiveScenarioTrigger()
    return when (rule.triggerProtection) {
        ScenarioTriggerProtection.NORMAL -> EffectiveScenarioTrigger()
        ScenarioTriggerProtection.SECOND_SLIDE -> EffectiveScenarioTrigger(forceSecondSlide = true)
        ScenarioTriggerProtection.NARROW_EDGE -> EffectiveScenarioTrigger(narrowEdgeWidth = true)
        ScenarioTriggerProtection.DISABLE_TRIGGER -> EffectiveScenarioTrigger(hideTrigger = true)
    }
}

internal fun effectiveTriggerWidthPercent(baseWidthPercent: Int, narrowEdgeWidth: Boolean): Int {
    val base = baseWidthPercent.coerceIn(1, 20)
    return if (narrowEdgeWidth) (base / 2).coerceIn(1, 10) else base
}

internal fun hasActiveConditionalScenarioRules(state: GlobalMinusOneState): Boolean =
    state.advancedConfig.scenarioModes.any {
        it.enabled && it.systemCondition != ScenarioSystemCondition.ANY
    }
