package com.example.globalminusone.ui.panel.file

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.globalminusone.data.FileBrowserBookmark
import com.example.globalminusone.system.file.BrowserEntry
import com.example.globalminusone.system.file.entry
import com.example.globalminusone.system.file.location
import com.example.globalminusone.ui.AppIcons as Icons
import com.example.globalminusone.ui.panel.PanelConfirmDialog
import com.example.globalminusone.ui.panel.PanelPalette
import com.example.globalminusone.ui.shared.GmoConfirmSpec

@Composable
internal fun FileBrowserBookmarksView(
    bookmarks: List<FileBrowserBookmark>,
    isFavorites: Boolean,
    palette: PanelPalette,
    modifier: Modifier = Modifier,
    onOpenEntry: (BrowserEntry) -> Unit,
    onRemoveFavorite: (FileBrowserBookmark) -> Unit
) {
    val distinctEntries = remember(bookmarks) {
        bookmarks.distinctBy { it.location().key }.map { it to it.entry() }
    }
    var pendingRemove by remember { mutableStateOf<FileBrowserBookmark?>(null) }
    LazyColumn(modifier = modifier.fillMaxWidth(), contentPadding = PaddingValues(8.dp)) {
        if (distinctEntries.isEmpty()) {
            item(key = "bookmarks-empty") {
                val hint = if (isFavorites) "暂无收藏；可从文件菜单收藏文件或目录" else "暂无最近访问"
                Text(hint, Modifier.fillMaxWidth().padding(24.dp), color = palette.textSecondary)
            }
        }
        items(distinctEntries, key = { (_, entry) -> entry.location.key }) { (saved, entry) ->
            Column(Modifier.fillMaxWidth()) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 64.dp)
                        .clickable { onOpenEntry(entry) }
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(if (entry.isDirectory) Icons.Folder else Icons.Storage, null, tint = palette.accent)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(saved.title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium)
                        Text(
                            entry.location.path ?: entry.location.title,
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            color = palette.textSecondary
                        )
                    }
                    if (isFavorites) {
                        IconButton(onClick = { pendingRemove = saved }) {
                            Icon(Icons.Close, "移除收藏")
                        }
                    }
                }
                HorizontalDivider(color = palette.cardBorder.copy(alpha = .3f))
            }
        }
    }
    pendingRemove?.let { target ->
        PanelConfirmDialog(
            spec = GmoConfirmSpec(
                title = "移除收藏？",
                message = "确定要将「${target.title}」从文件收藏中移除吗？",
                confirmLabel = "确认移除",
                destructive = true,
                onConfirm = { onRemoveFavorite(target) }
            ),
            onDismiss = { pendingRemove = null }
        )
    }
}
