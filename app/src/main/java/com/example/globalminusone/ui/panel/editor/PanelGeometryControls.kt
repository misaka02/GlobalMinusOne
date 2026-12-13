package com.example.globalminusone.ui.panel.editor

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.globalminusone.data.ThemeConfig
import com.example.globalminusone.data.policy.ScreenFormFactorPolicy
import com.example.globalminusone.data.policy.WindowWidthSizeClass
import com.example.globalminusone.data.policy.normalizedPanelGeometry
import com.example.globalminusone.data.policy.resolveDefaultLargeScreenPanelWidthCapDp
import com.example.globalminusone.ui.panel.LocalPanelPalette
import com.example.globalminusone.ui.panel.PanelOverlayTokens
import com.example.globalminusone.ui.panel.panelOverlayTokens
import com.example.globalminusone.ui.panel.shell.InspectorSheetConfig
import com.example.globalminusone.ui.panel.shell.InspectorSheetContainer
import kotlin.math.roundToInt

/** Live non-occluding slider + exact numeric inspector for panel dimensions and position. */
@Composable
internal fun PanelGeometryControls(theme: ThemeConfig, onCommit: (ThemeConfig) -> Unit, onDismiss: () -> Unit) {
    val palette = LocalPanelPalette.current
    val tokens = panelOverlayTokens(palette)
    var editingField by remember { mutableStateOf<String?>(null) }
    val current by rememberUpdatedState(theme)
    PropertyModalBack { if (editingField != null) editingField = null else onDismiss() }
    InspectorSheetContainer(
        config = InspectorSheetConfig(
            title = "面板位置与大小",
            subtitle = "拖动滑条实时透视画布，点击数字可精确输入",
            peekLabel = "正在预览面板尺寸 · 点击恢复",
            showExpandToggle = false
        ),
        accent = palette.accent,
        tokens = tokens,
        onDismiss = onDismiss
    ) {
        GeometrySliderList(current, palette.accent, tokens, onCommit, { editingField = it }, Modifier.weight(1f, fill = false))
        GeometryFooterRow(
            accent = palette.accent,
            onReset = {
                onCommit(current.copy(panelWidthPercent = 70, panelHeightPercent = 100,
                    panelHorizontalOffsetPercent = 0, panelVerticalPositionPercent = 50))
            },
            onDismiss = onDismiss
        )
    }
    editingField?.let { field ->
        GeometryExactFieldDialog(field, current, onCommit) { editingField = null }
    }
}

@Suppress("LongParameterList")
@Composable
private fun GeometrySliderList(
    current: ThemeConfig,
    accent: Color,
    tokens: PanelOverlayTokens,
    onCommit: (ThemeConfig) -> Unit,
    onEditField: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val config = LocalConfiguration.current
    val capDp = resolveDefaultLargeScreenPanelWidthCapDp(
        screenWidthDp = config.screenWidthDp.toFloat(),
        screenHeightDp = config.screenHeightDp.toFloat(),
        smallestWidthDp = config.smallestScreenWidthDp.toFloat(),
        panelWidthPercent = current.panelWidthPercent,
        ignoreLargeScreenWidthCap = current.ignoreLargeScreenWidthCap
    )
    val isWideWindow = ScreenFormFactorPolicy.resolveWidthSizeClass(config.screenWidthDp.toFloat()) !=
        WindowWidthSizeClass.COMPACT
    Column(modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        GeometrySliderRow("宽度", current.panelWidthPercent, 30..100, accent, tokens,
            onSlide = { onCommit(current.copy(panelWidthPercent = it).normalizedPanelGeometry()) },
            onTapExact = { onEditField("宽度") })
        if (capDp != null) {
            Text(
                "大屏默认宽度已保护至 ${capDp.toInt()}dp（拖动超限或开启下方超宽开关可解除）",
                color = tokens.textPrimary.copy(alpha = 0.72f),
                fontSize = 11.sp
            )
        }
        if (isWideWindow) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "大屏允许超宽面板",
                    color = tokens.textPrimary,
                    fontSize = 12.sp,
                    modifier = Modifier.weight(1f)
                )
                Switch(
                    checked = current.ignoreLargeScreenWidthCap,
                    onCheckedChange = { onCommit(current.copy(ignoreLargeScreenWidthCap = it)) }
                )
            }
        }
        GeometrySliderRow("高度", current.panelHeightPercent, 30..100, accent, tokens,
            onSlide = { onCommit(current.copy(panelHeightPercent = it).normalizedPanelGeometry()) },
            onTapExact = { onEditField("高度") })
        GeometrySliderRow("横向位置", current.panelHorizontalOffsetPercent, 0..100, accent, tokens,
            onSlide = { onCommit(current.copy(panelHorizontalOffsetPercent = it).normalizedPanelGeometry()) },
            onTapExact = { onEditField("横向位置") })
        GeometrySliderRow("纵向位置", current.panelVerticalPositionPercent, 0..100, accent, tokens,
            onSlide = { onCommit(current.copy(panelVerticalPositionPercent = it).normalizedPanelGeometry()) },
            onTapExact = { onEditField("纵向位置") })
    }
}

@Composable
private fun GeometryFooterRow(accent: Color, onReset: () -> Unit, onDismiss: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = onReset, modifier = Modifier.height(38.dp), shape = RoundedCornerShape(10.dp)) {
            Text("复位", fontSize = 12.5.sp)
        }
        Button(
            onClick = onDismiss,
            modifier = Modifier.weight(1f).height(38.dp),
            shape = RoundedCornerShape(10.dp),
            colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = Color.White)
        ) { Text("完成", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold) }
    }
}

@Composable
private fun GeometryExactFieldDialog(
    field: String,
    current: ThemeConfig,
    onCommit: (ThemeConfig) -> Unit,
    onDismiss: () -> Unit
) {
    val value = when (field) {
        "宽度" -> current.panelWidthPercent
        "高度" -> current.panelHeightPercent
        "横向位置" -> current.panelHorizontalOffsetPercent
        else -> current.panelVerticalPositionPercent
    }
    val minVal = if (field == "宽度" || field == "高度") 30 else 0
    ExactNumberInput("面板$field（%）", value, minVal, 100, onCommit = { edited ->
        onCommit(when (field) {
            "宽度" -> current.copy(panelWidthPercent = edited)
            "高度" -> current.copy(panelHeightPercent = edited)
            "横向位置" -> current.copy(panelHorizontalOffsetPercent = edited)
            else -> current.copy(panelVerticalPositionPercent = edited)
        }.normalizedPanelGeometry())
    }, onDismiss = onDismiss)
}

@Suppress("LongParameterList")
@Composable
private fun GeometrySliderRow(
    label: String,
    value: Int,
    range: IntRange,
    accent: Color,
    tokens: PanelOverlayTokens,
    onSlide: (Int) -> Unit,
    onTapExact: () -> Unit
) {
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(label, color = tokens.textPrimary, fontSize = 12.5.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
            Surface(onClick = onTapExact, shape = RoundedCornerShape(7.dp), color = tokens.chipBg) {
                Text("$value%", color = accent, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp))
            }
        }
        Slider(
            value = value.toFloat(),
            onValueChange = { onSlide(it.roundToInt().coerceIn(range)) },
            valueRange = range.first.toFloat()..range.last.toFloat()
        )
    }
}
