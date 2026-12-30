@file:Suppress("MatchingDeclarationName")

package com.example.globalminusone.ui.settings

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.NonRestartableComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.globalminusone.data.ComponentItem
import com.example.globalminusone.data.ComponentType
import com.example.globalminusone.data.GlobalMinusOneState
import com.example.globalminusone.data.LayoutMutationResult
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.PageConfig
import com.example.globalminusone.data.operations.flattenComponents
import com.example.globalminusone.data.style.GmoMetricsDp
import com.example.globalminusone.theme.GmoTheme
import com.example.globalminusone.ui.collectStateSlice
import com.example.globalminusone.ui.shared.GmoConfirmSpec
import com.example.globalminusone.ui.shared.WorkspaceConfirmDialog
import com.example.globalminusone.ui.shared.WorkspaceDialogFrame

internal data class BoundWidgetEntry(
    val pageId: String,
    val pageLabel: String,
    val component: ComponentItem
)

internal fun collectBoundWidgets(state: GlobalMinusOneState): List<BoundWidgetEntry> = collectBoundWidgets(state.pages)

internal fun collectBoundWidgets(pages: List<PageConfig>): List<BoundWidgetEntry> = buildList {
    pages.forEachIndexed { idx, page ->
        val pageTitle = page.name.ifBlank { "第 ${idx + 1} 页" }
        val scopePrefix = if (page.subPanelId.isEmpty()) pageTitle else "子面板 · $pageTitle"
        page.components.flattenComponents()
            .filter { it.type == ComponentType.APP_WIDGET }
            .forEach { add(BoundWidgetEntry(page.id, scopePrefix, it)) }
    }
}

@Composable
internal fun WidgetSafeModeDialog(
    repository: MinusOneRepository,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val (pages, safeMode, layoutLocked) = repository.collectStateSlice {
        Triple(it.pages, it.advancedConfig.widgetSafeMode, it.advancedConfig.layoutLocked)
    }.value
    val widgets = remember(pages) { collectBoundWidgets(pages) }
    var pendingRemove by remember { mutableStateOf<BoundWidgetEntry?>(null) }

    WorkspaceDialogFrame(
        title = "小部件安全模式与管理",
        subtitle = "异常小部件导致闪烁或崩溃时，可暂挂渲染并定向移除",
        onDismiss = onDismiss,
        confirmButton = { TextButton(onClick = onDismiss) { Text("完成") } }
    ) {
        WorkspaceSwitchRow(
            title = "小部件安全模式（暂停渲染）",
            checked = safeMode,
            onCheckedChange = { enabled ->
                repository.updateAdvancedConfig { it.copy(widgetSafeMode = enabled) }
            },
            subtitle = "开启后停止绑定刷新并显示占位提示"
        )
        WidgetBoundListSection(
            widgets = widgets,
            locked = layoutLocked
        ) { entry ->
            pendingRemove = entry
        }
    }
    pendingRemove?.let { entry ->
        val label = entry.component.title.ifBlank { "桌面小部件" }
        WorkspaceConfirmDialog(
            spec = GmoConfirmSpec(
                title = "移除小部件？",
                message = "确定要从「${entry.pageLabel}」移除「$label」吗？移除后需重新绑定。",
                confirmLabel = "确认移除",
                destructive = true,
                onConfirm = {
                    val removed = repository.tryRemoveComponent(entry.pageId, entry.component.id)
                    if (removed == LayoutMutationResult.APPLIED) {
                        repository.flushPendingPersistenceAsync()
                        Toast.makeText(context, "已移除小部件，正在确认保存", Toast.LENGTH_SHORT).show()
                    } else {
                        Toast.makeText(context, "布局已锁定，请先解锁后移除", Toast.LENGTH_SHORT).show()
                    }
                }
            ),
            onDismiss = { pendingRemove = null }
        )
    }
}

@NonRestartableComposable
@Composable
private fun WidgetBoundListSection(
    widgets: List<BoundWidgetEntry>,
    locked: Boolean,
    onRemove: (BoundWidgetEntry) -> Unit
) {
    val colors = GmoTheme.colors
    Column(modifier = Modifier.height(220.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text = "已配置小部件（${widgets.size}）",
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            color = colors.accentText
        )
        if (widgets.isEmpty()) {
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Text("当前布局中暂无小部件组件", fontSize = 13.sp, color = colors.textSecondary)
            }
        } else {
            LazyColumn(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                items(widgets, key = { "${it.pageId}_${it.component.id}" }) { entry ->
                    WidgetBoundRow(entry = entry, locked = locked, onRemove = { onRemove(entry) })
                }
            }
        }
    }
}

@NonRestartableComposable
@Composable
private fun WidgetBoundRow(
    entry: BoundWidgetEntry,
    locked: Boolean,
    onRemove: () -> Unit
) {
    val colors = GmoTheme.colors
    val label = entry.component.title.ifBlank { "桌面小部件" }
    val idTag = if (entry.component.widgetId > 0) " · ID ${entry.component.widgetId}" else " · 未绑定"
    Surface(
        shape = RoundedCornerShape(GmoMetricsDp.WELL_RADIUS.dp),
        color = colors.surfaceWell
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text(label, fontSize = 13.5.sp, fontWeight = FontWeight.Medium, color = colors.textPrimary)
                Text("${entry.pageLabel}$idTag", fontSize = 11.5.sp, color = colors.textSecondary)
            }
            FilledTonalButton(
                enabled = !locked,
                onClick = onRemove,
                colors = ButtonDefaults.filledTonalButtonColors(
                    containerColor = colors.destructiveSoft,
                    contentColor = colors.destructive
                )
            ) {
                Text(if (locked) "已锁定" else "移除")
            }
        }
    }
}
