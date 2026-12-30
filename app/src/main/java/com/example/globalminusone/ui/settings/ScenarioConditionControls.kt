package com.example.globalminusone.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.example.globalminusone.data.policy.ScenarioSystemCondition
import com.example.globalminusone.ui.shared.GmoHorizontalPresetRail
import com.example.globalminusone.ui.shared.GmoPresetChipItem
import com.example.globalminusone.ui.shared.GmoSegmentOption
import com.example.globalminusone.ui.shared.GmoSegmentedControl

@Composable
internal fun ScenarioSystemConditionRow(
    selected: ScenarioSystemCondition,
    useAllApps: Boolean,
    onSelectCondition: (ScenarioSystemCondition) -> Unit,
    onToggleAllApps: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    val scopeOptions = remember {
        listOf(
            GmoSegmentOption(false, "按指定应用"),
            GmoSegmentOption(true, "全局条件")
        )
    }
    val conditionItems = remember {
        ScenarioSystemCondition.entries.map { GmoPresetChipItem(it, it.label) }
    }
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        GmoSegmentedControl(
            options = scopeOptions,
            selected = useAllApps,
            onSelect = onToggleAllApps
        )
        GmoHorizontalPresetRail(
            items = conditionItems,
            selected = selected,
            onSelect = onSelectCondition
        )
    }
}
