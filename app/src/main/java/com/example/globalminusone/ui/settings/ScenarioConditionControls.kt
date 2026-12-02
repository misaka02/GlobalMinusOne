package com.example.globalminusone.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.globalminusone.data.policy.ScenarioSystemCondition

@Composable
internal fun ScenarioSystemConditionRow(
    selected: ScenarioSystemCondition,
    useAllApps: Boolean,
    onSelectCondition: (ScenarioSystemCondition) -> Unit,
    onToggleAllApps: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    LazyRow(modifier = modifier, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        item(key = "all_apps_toggle") {
            FilterChip(
                selected = useAllApps,
                onClick = { onToggleAllApps(!useAllApps) },
                label = { Text(if (useAllApps) "全局条件(不限应用)" else "按指定应用", fontSize = 11.sp) }
            )
        }
        items(ScenarioSystemCondition.entries, key = { it.name }) { cond ->
            FilterChip(
                selected = selected == cond,
                onClick = { onSelectCondition(cond) },
                label = { Text(cond.label, fontSize = 11.sp) }
            )
        }
    }
}
