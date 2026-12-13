package com.example.globalminusone.ui.panel.editor

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.globalminusone.data.SuspensionBallConfig
import com.example.globalminusone.data.TriggerConfig
import com.example.globalminusone.data.TriggerPosition
import com.example.globalminusone.data.TriggerWay
import com.example.globalminusone.data.policy.TriggerSpotConfig
import com.example.globalminusone.data.policy.TriggerSpotType
import com.example.globalminusone.data.policy.spotToSuspensionBallConfig
import com.example.globalminusone.data.policy.spotToTriggerConfig
import com.example.globalminusone.ui.panel.PanelPalette

internal data class MultiSpotDragProjection(
    val effectiveTrigger: TriggerConfig,
    val effectiveBall: SuspensionBallConfig,
    val onUpdateTrigger: ((TriggerConfig) -> TriggerConfig) -> Unit,
    val onUpdateBall: ((SuspensionBallConfig) -> SuspensionBallConfig) -> Unit,
    val enabledSpots: List<TriggerSpotConfig>,
    val selectedSpotId: String,
    val onSelectSpot: (String) -> Unit
)

@Composable
internal fun rememberMultiSpotDragProjection(
    rawTrigger: TriggerConfig,
    rawBall: SuspensionBallConfig,
    triggerSpots: List<TriggerSpotConfig>,
    onUpdateTrigger: ((TriggerConfig) -> TriggerConfig) -> Unit,
    onUpdateBall: ((SuspensionBallConfig) -> SuspensionBallConfig) -> Unit,
    onUpdateTriggerSpot: ((String, (TriggerSpotConfig) -> TriggerSpotConfig) -> Unit)?
): MultiSpotDragProjection {
    val enabledSpots = remember(triggerSpots) { triggerSpots.filter { it.enabled } }
    var selectedSpotId by remember {
        mutableStateOf(enabledSpots.firstOrNull()?.id.orEmpty())
    }
    LaunchedEffect(enabledSpots) {
        if (enabledSpots.none { it.id == selectedSpotId }) {
            selectedSpotId = enabledSpots.firstOrNull()?.id.orEmpty()
        }
    }
    val selectedSpot = enabledSpots.firstOrNull { it.id == selectedSpotId } ?: enabledSpots.firstOrNull()
    if (selectedSpot == null || onUpdateTriggerSpot == null) {
        return MultiSpotDragProjection(rawTrigger, rawBall, onUpdateTrigger, onUpdateBall, emptyList(), "", {})
    }
    val effectiveTrigger = if (selectedSpot.spotType == TriggerSpotType.FLOATING_BALL) {
        rawTrigger.copy(triggerWay = TriggerWay.SUSPENSION_BALL)
    } else {
        spotToTriggerConfig(selectedSpot, rawTrigger)
    }
    val effectiveBall = spotToSuspensionBallConfig(selectedSpot, rawBall)
    val mappedUpdateTrigger: ((TriggerConfig) -> TriggerConfig) -> Unit = { transform ->
        onUpdateTriggerSpot(selectedSpot.id) { cur ->
            val next = transform(spotToTriggerConfig(cur, rawTrigger))
            val safeEdge = if (next.triggerPosition == TriggerPosition.BOTH) cur.edge else next.triggerPosition
            cur.copy(
                edge = safeEdge,
                touchOffsetPercent = next.touchOffsetPercent,
                touchHeightPercent = next.touchHeightPercent,
                touchWidthPercent = next.touchWidthPercent
            )
        }
    }
    val mappedUpdateBall: ((SuspensionBallConfig) -> SuspensionBallConfig) -> Unit = { transform ->
        onUpdateTriggerSpot(selectedSpot.id) { cur ->
            val next = transform(spotToSuspensionBallConfig(cur, rawBall))
            cur.copy(ballPosXPercent = next.posXPercent, ballPosYPercent = next.posYPercent)
        }
    }
    return MultiSpotDragProjection(
        effectiveTrigger, effectiveBall, mappedUpdateTrigger, mappedUpdateBall,
        enabledSpots, selectedSpot.id, { selectedSpotId = it }
    )
}

@Composable
internal fun TriggerZoneMultiSpotBar(
    enabledSpots: List<TriggerSpotConfig>,
    selectedSpotId: String,
    palette: PanelPalette,
    hudBg: Color,
    hudTextPrimary: Color,
    onSelectSpot: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    if (enabledSpots.isEmpty()) return
    Surface(
        modifier = modifier.statusBarsPadding().padding(top = 10.dp, start = 12.dp, end = 12.dp),
        shape = RoundedCornerShape(16.dp),
        color = hudBg,
        border = BorderStroke(1.dp, palette.accent.copy(alpha = 0.28f)),
        shadowElevation = 6.dp
    ) {
        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            enabledSpots.forEach { spot ->
                val selected = spot.id == selectedSpotId
                Surface(
                    onClick = { onSelectSpot(spot.id) },
                    shape = RoundedCornerShape(10.dp),
                    color = if (selected) palette.accent else palette.accent.copy(alpha = 0.1f)
                ) {
                    Text(
                        text = spot.name,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        fontSize = 11.5.sp,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                        color = if (selected) Color.White else hudTextPrimary
                    )
                }
            }
        }
    }
}
