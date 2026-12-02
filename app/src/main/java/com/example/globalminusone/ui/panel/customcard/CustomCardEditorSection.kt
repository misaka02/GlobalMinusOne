package com.example.globalminusone.ui.panel.customcard

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.globalminusone.data.ComponentItem
import com.example.globalminusone.data.ComponentType
import com.example.globalminusone.data.customcard.BuiltInCustomCardTemplates
import com.example.globalminusone.data.customcard.CustomCardInstallRecord
import com.example.globalminusone.data.customcard.CustomCardManifest
import com.example.globalminusone.data.customcard.CustomCardPackageStore
import com.example.globalminusone.data.customcard.CustomCardStoreRegistry
import com.example.globalminusone.data.customcard.DeclarativeTemplateEvaluator
import com.example.globalminusone.ui.AppIcons as Icons
import com.example.globalminusone.ui.panel.editor.ComponentEditDraft

@Composable
internal fun AddComponentCustomCardSubPage(
    accent: Color,
    primaryText: Color,
    secondaryText: Color,
    itemBg: Color,
    itemBorderColor: Color,
    onAdd: (ComponentItem, String) -> Boolean
) {
    val context = LocalContext.current
    val store = remember(context) { CustomCardPackageStore.forAppFilesDir(context.filesDir) }
    val storeRevision by CustomCardStoreRegistry.revision.collectAsState()
    val cards = remember(storeRevision) { store.listInstalled().filter { it.meta.enabled } }

    Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
            text = "更多 `.gmocard.json` / `.gmocard.zip` 卡片可在「主应用 → 设置 → 配置、备份与迁移 → 自定义卡片」导入与管理。",
            color = secondaryText,
            fontSize = 11.sp
        )
        if (cards.isEmpty()) {
            CustomCardEmptyTemplatesBox(
                primaryText = primaryText,
                secondaryText = secondaryText,
                itemBg = itemBg,
                itemBorderColor = itemBorderColor,
                onInstallSamples = { installBuiltInTemplates(store) }
            )
        } else {
            LazyColumn(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(cards, key = { it.manifest.id }) { record ->
                    InstalledCustomCardRow(
                        record = record,
                        accent = accent,
                        primaryText = primaryText,
                        secondaryText = secondaryText,
                        itemBg = itemBg,
                        itemBorderColor = itemBorderColor,
                        onSelect = { addCustomCardComponent(record.manifest, onAdd) }
                    )
                }
            }
        }
    }
}

@Composable
private fun CustomCardEmptyTemplatesBox(
    primaryText: Color,
    secondaryText: Color,
    itemBg: Color,
    itemBorderColor: Color,
    onInstallSamples: () -> Unit
) {
    Surface(
        color = itemBg,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(0.8.dp, itemBorderColor),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("尚未安装自定义卡片", color = primaryText, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            Text(
                "可先一键安装 3 个官方示例模板（设备状态速览 / 轻量打卡计数 / GitHub 仓库探针）体验或按文档改写。",
                color = secondaryText,
                fontSize = 11.sp
            )
            FilledTonalButton(onClick = onInstallSamples) {
                Text("安装 3 个官方示例卡片")
            }
        }
    }
}

@Composable
private fun InstalledCustomCardRow(
    record: CustomCardInstallRecord,
    accent: Color,
    primaryText: Color,
    secondaryText: Color,
    itemBg: Color,
    itemBorderColor: Color,
    onSelect: () -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable(onClick = onSelect),
        color = itemBg,
        border = BorderStroke(0.8.dp, itemBorderColor),
        shape = RoundedCornerShape(10.dp)
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(Icons.Rounded.Code, contentDescription = null, tint = accent, modifier = Modifier.size(20.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "${record.manifest.name} · v${record.manifest.version}",
                    color = primaryText,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = record.manifest.description.ifBlank { record.manifest.id },
                    color = secondaryText,
                    fontSize = 11.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Icon(Icons.Rounded.Add, contentDescription = "添加", tint = accent, modifier = Modifier.size(18.dp))
        }
    }
}

@Composable
internal fun CustomCardPropertyEditorSection(
    draft: ComponentEditDraft,
    accent: Color,
    track: Color,
    textPrimary: Color,
    textSecondary: Color,
    onSyncLive: () -> Unit
) {
    val context = LocalContext.current
    val store = remember(context) { CustomCardPackageStore.forAppFilesDir(context.filesDir) }
    val storeRevision by CustomCardStoreRegistry.revision.collectAsState()
    val installed = remember(storeRevision) { store.listInstalled() }
    val activeManifest = installed.firstOrNull { it.manifest.id == draft.customCardId }?.manifest
    val currentProps = remember(activeManifest, draft.customCardPropsJson) {
        activeManifest?.let { DeclarativeTemplateEvaluator.mergeProps(it, draft.customCardPropsJson) }.orEmpty()
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
        Text("自定义卡片绑定", color = accent, fontSize = 11.sp, fontWeight = FontWeight.Bold)
        installed.forEach { rec ->
            CustomCardBindOptionRow(
                rec = rec,
                selected = rec.manifest.id == draft.customCardId,
                accent = accent,
                track = track,
                textPrimary = textPrimary,
                textSecondary = textSecondary,
                onClick = {
                    draft.customCardId = rec.manifest.id
                    if (draft.titleText.isBlank() || draft.titleText == ComponentType.CUSTOM_CARD.label) {
                        draft.titleText = rec.manifest.name
                    }
                    onSyncLive()
                }
            )
        }
        activeManifest?.let { manifest ->
            CustomCardPropFieldsList(manifest, currentProps, accent, track, textPrimary, textSecondary) { nextJson ->
                draft.customCardPropsJson = nextJson
                onSyncLive()
            }
        }
    }
}

@Composable
private fun CustomCardBindOptionRow(
    rec: CustomCardInstallRecord,
    selected: Boolean,
    accent: Color,
    track: Color,
    textPrimary: Color,
    textSecondary: Color,
    onClick: () -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable(onClick = onClick),
        color = if (selected) accent.copy(alpha = 0.16f) else track,
        shape = RoundedCornerShape(8.dp)
    ) {
        Row(modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = rec.manifest.name,
                color = if (selected) accent else textPrimary,
                fontSize = 12.sp,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                modifier = Modifier.weight(1f)
            )
            Text(rec.manifest.id, color = textSecondary, fontSize = 10.sp)
        }
    }
}

@Composable
private fun CustomCardPropFieldsList(
    manifest: CustomCardManifest,
    currentProps: Map<String, String>,
    accent: Color,
    track: Color,
    textPrimary: Color,
    textSecondary: Color,
    onEncodedChange: (String) -> Unit
) {
    manifest.propsSchema.forEach { field ->
        Text(field.label, color = textSecondary, fontSize = 10.sp)
        Surface(modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)), color = track) {
            Box(modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp).heightIn(min = 24.dp)) {
                BasicTextField(
                    value = currentProps[field.key].orEmpty(),
                    onValueChange = { updated ->
                        val next = currentProps.toMutableMap().apply { put(field.key, updated) }
                        onEncodedChange(DeclarativeTemplateEvaluator.encodeProps(next))
                    },
                    singleLine = true,
                    textStyle = TextStyle(color = textPrimary, fontSize = 12.sp),
                    cursorBrush = SolidColor(accent),
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }
}

private fun addCustomCardComponent(m: CustomCardManifest, onAdd: (ComponentItem, String) -> Boolean) {
    onAdd(
        ComponentItem(
            type = ComponentType.CUSTOM_CARD,
            title = m.name,
            showTitle = false,
            w = m.defaultW,
            h = m.defaultH,
            customCardId = m.id
        ),
        "已添加自定义卡片「${m.name}」"
    )
}

internal fun installBuiltInTemplates(store: CustomCardPackageStore): Int {
    var count = 0
    for (tpl in BuiltInCustomCardTemplates.all) {
        val staged = store.inspectPackage(tpl.jsonBundle.toByteArray(Charsets.UTF_8), tpl.fileName).getOrNull() ?: continue
        if (store.commitImport(staged).isSuccess) count++
    }
    return count
}
