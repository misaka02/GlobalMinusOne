package com.example.globalminusone.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.policy.PanelOpenPageMode
import com.example.globalminusone.data.policy.buildPanelOpenPageChoices
import com.example.globalminusone.data.policy.describePanelOpenPageSetting
import com.example.globalminusone.data.state.OpenPageSlice
import com.example.globalminusone.ui.collectStateSlice
import com.example.globalminusone.ui.shared.WorkspaceDialogFrame
import com.example.globalminusone.ui.shared.WorkspaceDialogChoiceRow

@Composable
internal fun PanelOpenPagePreferenceRow(
    repository: MinusOneRepository
) {
    val openSlice by repository.collectStateSlice {
        OpenPageSlice(
            pages = it.pages,
            subPanels = it.subPanels,
            panelOpenPageMode = it.advancedConfig.panelOpenPageMode,
            lockedOpenPageId = it.advancedConfig.lockedOpenPageId
        )
    }
    val summary = remember(openSlice) {
        describePanelOpenPageSetting(
            pages = openSlice.pages,
            subPanels = openSlice.subPanels,
            mode = openSlice.panelOpenPageMode,
            lockedOpenPageId = openSlice.lockedOpenPageId
        )
    }
    val writeFeedback = rememberSettingsWriteFeedback(repository)
    var showDialog by remember { mutableStateOf(false) }
    PreferenceItem(
        title = "唤出时默认页面",
        summary = "$summary\n可选打开上次离开的面板，或固定打开某一页/子面板",
        onClick = { showDialog = true }
    )
    if (showDialog) {
        PanelOpenPageDialog(
            slice = openSlice,
            onChooseLastPage = {
                val saved = repository.updateAdvancedConfig {
                    it.copy(panelOpenPageMode = PanelOpenPageMode.LAST_VISITED)
                }
                if (writeFeedback.reportIfFailed(saved, defaultMessage = "保存默认唤出页面失败，请重试")) {
                    showDialog = false
                }
            },
            onSelectLockPage = { pageId ->
                val saved = repository.updateAdvancedConfig {
                    it.copy(
                        panelOpenPageMode = PanelOpenPageMode.LOCKED_PAGE,
                        lockedOpenPageId = pageId
                    )
                }
                if (writeFeedback.reportIfFailed(saved, defaultMessage = "保存默认唤出页面失败，请重试")) {
                    showDialog = false
                }
            },
            onDismiss = { showDialog = false }
        )
    }
}

@Composable
private fun PanelOpenPageDialog(
    slice: OpenPageSlice,
    onChooseLastPage: () -> Unit,
    onSelectLockPage: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val choices = remember(slice.pages, slice.subPanels) { buildPanelOpenPageChoices(slice.pages, slice.subPanels) }
    val mode = slice.panelOpenPageMode
    val lockedId = slice.lockedOpenPageId
    val fallbackRootId = remember(choices) { choices.firstOrNull { !it.isSubPanel }?.pageId.orEmpty() }
    val activeLockedId = if (mode == PanelOpenPageMode.LOCKED_PAGE) {
        choices.firstOrNull { it.pageId == lockedId }?.pageId ?: fallbackRootId
    } else ""

    WorkspaceDialogFrame(
        title = "唤出时默认页面",
        subtitle = "选择记住上次位置或锁定打开指定页/子面板",
        onDismiss = onDismiss,
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("关闭") }
        }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 380.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            WorkspaceDialogChoiceRow(
                label = PanelOpenPageMode.LAST_VISITED.label,
                subtitle = "保留退出前的页面或子面板位置",
                selected = mode == PanelOpenPageMode.LAST_VISITED,
                onClick = onChooseLastPage
            )
            HorizontalDivider(modifier = Modifier.padding(vertical = 2.dp))
            choices.forEach { choice ->
                WorkspaceDialogChoiceRow(
                    label = choice.label,
                    subtitle = choice.subtitle,
                    selected = mode == PanelOpenPageMode.LOCKED_PAGE && activeLockedId == choice.pageId,
                    onClick = { onSelectLockPage(choice.pageId) }
                )
            }
        }
    }
}
