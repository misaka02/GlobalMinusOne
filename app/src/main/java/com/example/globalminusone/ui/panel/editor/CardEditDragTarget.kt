package com.example.globalminusone.ui.panel.editor

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.globalminusone.data.ComponentItem
import com.example.globalminusone.data.ComponentType
import com.example.globalminusone.data.isContainerType
import com.example.globalminusone.data.policy.isContainerGridIconItem
import com.example.globalminusone.ui.AppIcons as Icons
import com.example.globalminusone.ui.panel.LocalPanelPalette
import com.example.globalminusone.ui.panel.cards.LocalContainerGridIconCell
import com.example.globalminusone.ui.panel.container.LocalFolderEditAction

/** Container content and its trailing layout/menu controls remain reachable while the parent can be dragged. */
@Composable
internal fun BoxScope.cardEditDragTarget(item: ComponentItem): Modifier = when {
    LocalContainerGridIconCell.current && isContainerGridIconItem(item) -> Modifier.matchParentSize()
    LocalFolderEditAction.current != null && !item.type.isContainerType() -> Modifier.fillMaxSize().padding(end = 36.dp)
    item.type == ComponentType.FOLDER -> Modifier.matchParentSize()
    !item.type.isContainerType() -> Modifier.matchParentSize()
    item.type == ComponentType.CONTAINER_BOX && item.containerCompact -> Modifier.align(Alignment.TopStart)
        .fillMaxWidth().padding(end = 124.dp).height(44.dp)
    item.showTitle && item.title.isNotBlank() -> Modifier.align(Alignment.TopStart)
        .fillMaxWidth().padding(end = 112.dp).height(36.dp)
    else -> Modifier.align(Alignment.TopStart).fillMaxWidth().padding(end = 112.dp).height(32.dp)
}.semantics { contentDescription = "长按拖动${item.title.ifBlank { "卡片" }}" }

@Composable
internal fun ContainerDragHint(item: ComponentItem) {
    if (!LocalContainerGridIconCell.current && item.type == ComponentType.CONTAINER_BOX && (!item.showTitle || item.title.isBlank())) {
        val palette = LocalPanelPalette.current
        Box(Modifier.fillMaxSize().padding(4.dp), contentAlignment = Alignment.TopStart) {
            Surface(
                shape = RoundedCornerShape(999.dp),
                color = palette.accent.copy(alpha = 0.14f),
                border = BorderStroke(0.6.dp, palette.accent.copy(alpha = 0.35f))
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    Icon(Icons.Rounded.DragHandle, contentDescription = null, tint = palette.accent, modifier = Modifier.size(12.dp))
                    Text("拖动", color = palette.accent, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}
