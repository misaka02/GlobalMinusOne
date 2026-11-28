package com.example.globalminusone.ui.panel.tools

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.globalminusone.data.policy.QuickCalculatorEngine
import com.example.globalminusone.ui.panel.cards.LocalCardColors

private val CALC_ROWS = listOf(
    listOf("C", "( )", "⌫", "÷"),
    listOf("7", "8", "9", "×"),
    listOf("4", "5", "6", "-"),
    listOf("1", "2", "3", "+"),
    listOf("0", ".", "%", "=")
)

@Composable
internal fun QuickCalculatorCardContent() {
    val context = LocalContext.current
    val palette = LocalCardColors.current
    var expression by rememberSaveable { mutableStateOf("") }
    val preview = remember(expression) { QuickCalculatorEngine.evaluate(expression) }

    Column(
        modifier = Modifier.fillMaxSize().padding(6.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        CalculatorDisplayBox(
            expression = expression,
            preview = preview,
            paletteAccent = palette.accent,
            textPrimary = palette.textPrimary,
            textSecondary = palette.textSecondary,
            onCopy = { text ->
                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                cm?.setPrimaryClip(ClipData.newPlainText("计算结果", text))
                Toast.makeText(context, "已复制: $text", Toast.LENGTH_SHORT).show()
            }
        )
        CALC_ROWS.forEach { rowTokens ->
            Row(
                modifier = Modifier.fillMaxWidth().weight(1f),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                rowTokens.forEach { token ->
                    CalculatorKeyTile(
                        token = token,
                        accent = palette.accent,
                        textPrimary = palette.textPrimary,
                        onClick = {
                            if (token == "=") preview?.let { expression = it }
                            else expression = QuickCalculatorEngine.appendToken(expression, token)
                        },
                        modifier = Modifier.weight(1f).fillMaxSize()
                    )
                }
            }
        }
    }
}

@Composable
private fun CalculatorDisplayBox(
    expression: String,
    preview: String?,
    paletteAccent: Color,
    textPrimary: Color,
    textSecondary: Color,
    onCopy: (String) -> Unit
) {
    val copyTarget = preview ?: expression.takeIf { it.isNotBlank() }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(textPrimary.copy(alpha = 0.06f))
            .border(0.6.dp, textPrimary.copy(alpha = 0.14f), RoundedCornerShape(10.dp))
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = expression.ifEmpty { "0" },
                color = textSecondary,
                fontSize = 12.sp,
                fontFamily = FontFamily.Monospace,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            if (copyTarget != null) {
                Text(
                    text = "复制",
                    color = paletteAccent,
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(paletteAccent.copy(alpha = 0.14f))
                        .clickable { onCopy(copyTarget) }
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                )
            }
        }
        Text(
            text = preview ?: expression.ifEmpty { "0" },
            color = textPrimary,
            fontSize = 18.sp,
            fontWeight = FontWeight.Bold,
            fontFamily = FontFamily.Monospace,
            textAlign = TextAlign.End,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.fillMaxWidth()
        )
    }
}

@Composable
private fun CalculatorKeyTile(
    token: String,
    accent: Color,
    textPrimary: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val isEquals = token == "="
    val isOperator = token in setOf("÷", "×", "-", "+", "%")
    val bg = when {
        isEquals -> accent.copy(alpha = 0.88f)
        isOperator -> accent.copy(alpha = 0.16f)
        else -> textPrimary.copy(alpha = 0.08f)
    }
    val fg = when {
        isEquals -> Color.White
        isOperator -> accent
        else -> textPrimary
    }
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(bg)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(text = token, color = fg, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
    }
}
