package com.example.globalminusone.ui.settings

import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.policy.CustomSpotlightPrefix
import com.example.globalminusone.theme.GmoTheme
import com.example.globalminusone.ui.collectStateSlice
import com.example.globalminusone.ui.shared.GmoConfirmSpec
import com.example.globalminusone.ui.shared.WorkspaceConfirmDialog
import com.example.globalminusone.ui.shared.WorkspaceDialogFrame

@Composable
internal fun SpotlightPrefixSettingsDialog(
    repository: MinusOneRepository,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val colors = GmoTheme.colors
    val customList by repository.collectStateSlice { it.advancedConfig.customSpotlightPrefixes }
    var prefixInput by remember { mutableStateOf("") }
    var labelInput by remember { mutableStateOf("") }
    var templateInput by remember { mutableStateOf("") }
    var editingOriginalPrefix by remember { mutableStateOf<String?>(null) }
    var attemptedSubmit by remember { mutableStateOf(false) }
    var pendingDelete by remember { mutableStateOf<CustomSpotlightPrefix?>(null) }

    val validation = validateSpotlightPrefixInput(
        prefixInput = prefixInput,
        labelInput = labelInput,
        templateInput = templateInput,
        existing = customList,
        editingOriginalPrefix = editingOriginalPrefix
    )
    fun resetForm() {
        prefixInput = ""; labelInput = ""; templateInput = ""
        editingOriginalPrefix = null; attemptedSubmit = false
    }

    WorkspaceDialogFrame(
        title = "Spotlight 搜索指令前缀",
        subtitle = "在键盘快启输入「前缀 + 内容」直达自定义搜索（必须含 {q} 占位符）；内置 /shot /ocr /lock /home 动作",
        onDismiss = onDismiss,
        confirmButton = { TextButton(onClick = onDismiss) { Text("完成", color = colors.accentText) } }
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SpotlightPrefixFormSection(
                prefixInput = prefixInput,
                labelInput = labelInput,
                templateInput = templateInput,
                isEditing = editingOriginalPrefix != null,
                attemptedSubmit = attemptedSubmit,
                validation = validation,
                onPrefixChange = { prefixInput = it },
                onLabelChange = { labelInput = it },
                onTemplateChange = { templateInput = it },
                onCancelEdit = ::resetForm,
                onSubmit = {
                    attemptedSubmit = true
                    if (!validation.isValid) return@SpotlightPrefixFormSection
                    val entry = CustomSpotlightPrefix(validation.normalizedPrefix, labelInput.trim(), templateInput.trim())
                    if (saveSpotlightPrefixEntry(context, repository, entry, editingOriginalPrefix)) resetForm()
                }
            )
            LazyColumn(modifier = Modifier.heightIn(max = 220.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                itemsIndexed(customList, key = { idx, item -> "${item.prefix}_$idx" }) { _, item ->
                    SpotlightPrefixItemRow(
                        item = item,
                        editing = editingOriginalPrefix?.let { matchesSpotlightPrefix(it, item.prefix) } == true,
                        onEdit = {
                            editingOriginalPrefix = item.prefix
                            prefixInput = item.prefix.trim()
                            labelInput = item.label
                            templateInput = item.urlTemplate
                            attemptedSubmit = false
                        },
                        onDelete = { pendingDelete = item }
                    )
                }
            }
        }
    }
    pendingDelete?.let { target ->
        SpotlightPrefixDeleteDialog(
            target = target,
            repository = repository,
            onDeleted = {
                if (editingOriginalPrefix?.let { matchesSpotlightPrefix(it, target.prefix) } == true) resetForm()
            },
            onDismiss = { pendingDelete = null }
        )
    }
}

internal fun removeSpotlightPrefixFromList(
    existing: List<CustomSpotlightPrefix>,
    targetPrefix: String
): List<CustomSpotlightPrefix> = existing.filterNot { matchesSpotlightPrefix(it.prefix, targetPrefix) }

private fun saveSpotlightPrefixEntry(
    context: Context,
    repository: MinusOneRepository,
    entry: CustomSpotlightPrefix,
    originalKey: String?
): Boolean {
    val saved = repository.updateAdvancedConfig { cfg ->
        val next = if (originalKey != null) {
            cfg.customSpotlightPrefixes.map { existing ->
                if (matchesSpotlightPrefix(existing.prefix, originalKey)) entry else existing
            }
        } else {
            cfg.customSpotlightPrefixes + entry
        }
        cfg.copy(customSpotlightPrefixes = next)
    }
    val msg = when {
        !saved -> "保存搜索前缀失败，请重试"
        originalKey != null -> "已更新搜索前缀「${entry.prefix.trim()}」"
        else -> "已添加搜索前缀「${entry.prefix.trim()}」"
    }
    Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
    return saved
}

internal fun resolveSpotlightLabelError(
    prefixInput: String,
    labelInput: String,
    templateInput: String,
    attemptedSubmit: Boolean,
    validation: SpotlightPrefixValidationResult
): String? {
    val shouldReveal = attemptedSubmit ||
        labelInput.isNotEmpty() ||
        prefixInput.isNotBlank() ||
        templateInput.isNotBlank()
    return if (shouldReveal) validation.labelError else null
}

@Composable
private fun SpotlightPrefixFormSection(
    prefixInput: String,
    labelInput: String,
    templateInput: String,
    isEditing: Boolean,
    attemptedSubmit: Boolean,
    validation: SpotlightPrefixValidationResult,
    onPrefixChange: (String) -> Unit,
    onLabelChange: (String) -> Unit,
    onTemplateChange: (String) -> Unit,
    onCancelEdit: () -> Unit,
    onSubmit: () -> Unit
) {
    val colors = GmoTheme.colors
    val showPrefixErr = if (attemptedSubmit || prefixInput.isNotEmpty()) validation.prefixError else null
    val showLabelErr = resolveSpotlightLabelError(
        prefixInput = prefixInput,
        labelInput = labelInput,
        templateInput = templateInput,
        attemptedSubmit = attemptedSubmit,
        validation = validation
    )
    val showTemplateErr = if (attemptedSubmit || templateInput.isNotEmpty()) validation.templateError else null
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        com.example.globalminusone.ui.shared.GmoTextField(
            value = prefixInput,
            onValueChange = onPrefixChange,
            label = { Text("前缀(如 xhs)") },
            isError = showPrefixErr != null,
            supportingText = showPrefixErr?.let { err -> { Text(err, color = colors.destructive) } },
            singleLine = true,
            colors = colors,
            modifier = Modifier.weight(0.9f)
        )
        com.example.globalminusone.ui.shared.GmoTextField(
            value = labelInput,
            onValueChange = onLabelChange,
            label = { Text("显示名称") },
            isError = showLabelErr != null,
            supportingText = showLabelErr?.let { err -> { Text(err, color = colors.destructive) } },
            singleLine = true,
            colors = colors,
            modifier = Modifier.weight(1.1f)
        )
    }
    com.example.globalminusone.ui.shared.GmoTextField(
        value = templateInput,
        onValueChange = onTemplateChange,
        label = { Text("模板 URL（必须含 {q} 替换关键词）") },
        isError = showTemplateErr != null,
        supportingText = showTemplateErr?.let { err -> { Text(err, color = colors.destructive) } },
        singleLine = true,
        colors = colors,
        modifier = Modifier.fillMaxWidth()
    )
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
        if (isEditing) {
            com.example.globalminusone.ui.shared.GmoTextButton(
                onClick = onCancelEdit,
                contentColor = colors.textSecondary
            ) { Text("取消编辑") }
        }
        com.example.globalminusone.ui.shared.GmoTonalButton(
            enabled = validation.isValid,
            tone = com.example.globalminusone.ui.shared.GmoButtonTone.PRIMARY,
            onClick = onSubmit,
            modifier = Modifier.weight(1f)
        ) {
            Text(if (isEditing) "保存前缀修改" else "添加自定义指令前缀")
        }
    }
}

@Composable
private fun SpotlightPrefixDeleteDialog(
    target: CustomSpotlightPrefix,
    repository: MinusOneRepository,
    onDeleted: () -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    WorkspaceConfirmDialog(
        spec = GmoConfirmSpec(
            title = "删除搜索指令前缀？",
            message = "确定要删除前缀「${target.prefix.trim()} · ${target.label}」吗？",
            confirmLabel = "确认删除",
            destructive = true,
            onConfirm = {
                val deleted = repository.updateAdvancedConfig { cfg ->
                    cfg.copy(customSpotlightPrefixes = removeSpotlightPrefixFromList(cfg.customSpotlightPrefixes, target.prefix))
                }
                if (deleted) {
                    onDeleted()
                } else {
                    Toast.makeText(context, "删除搜索前缀失败（可能布局已锁定或存储受限）", Toast.LENGTH_SHORT).show()
                }
            }
        ),
        onDismiss = onDismiss
    )
}

@Composable
private fun SpotlightPrefixItemRow(
    item: CustomSpotlightPrefix,
    editing: Boolean,
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
    val colors = GmoTheme.colors
    Surface(
        shape = MaterialTheme.shapes.small,
        color = if (editing) colors.accentSoft else colors.surfaceWell
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("${item.prefix.trim()} · ${item.label}", fontSize = 13.sp, color = colors.textPrimary)
                Text(item.urlTemplate, fontSize = 11.sp, color = colors.textSecondary, maxLines = 1)
            }
            TextButton(onClick = onEdit) { Text("编辑", color = colors.accentText) }
            TextButton(onClick = onDelete) { Text("删除", color = colors.destructive) }
        }
    }
}
