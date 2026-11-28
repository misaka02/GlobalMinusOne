package com.example.globalminusone.data.policy

import com.example.globalminusone.data.GlobalMinusOneState
import kotlinx.serialization.Serializable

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

internal fun resolveScenarioTriggerProtection(
    state: GlobalMinusOneState,
    foregroundPackage: String
): EffectiveScenarioTrigger {
    if (foregroundPackage.isBlank()) return EffectiveScenarioTrigger()
    val rule = state.advancedConfig.scenarioModes.firstOrNull {
        it.enabled && it.packageName == foregroundPackage
    } ?: return EffectiveScenarioTrigger()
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
