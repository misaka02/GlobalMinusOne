package com.example.globalminusone.ui.panel.cards

import android.icu.text.AlphabeticIndex
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.globalminusone.data.policy.TabletAdaptiveUiPolicy
import com.example.globalminusone.ui.panel.gesture.ListScrollResetTracker
import com.example.globalminusone.ui.panel.gesture.buildUniqueGroupedLazyKeys
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

/** One background index per loaded list; searches only filter it, never rescan packages. */
@Composable
internal fun <T> IndexedSelectionList(
    entries: List<T>,
    key: (T) -> String,
    label: (T) -> String,
    searchText: (T) -> String = label,
    queryOverride: String? = null,
    modifier: Modifier = Modifier,
    minColumnWidthDp: Int = 300,
    maxColumns: Int = 3,
    row: @Composable (T) -> Unit
) {
    var inputQuery by rememberSaveable { mutableStateOf("") }
    val query = queryOverride ?: inputQuery
    val groups by produceState<List<AppLetterGroup<T>>>(emptyList(), entries) {
        value = withContext(Dispatchers.Default) {
            val index = AlphabeticIndex<Any>(Locale.SIMPLIFIED_CHINESE).addLabels(Locale.ENGLISH).buildImmutableIndex()
            groupAppsByLetter(entries, label) { index.getBucket(index.getBucketIndex(it))?.label.orEmpty() }
        }
    }
    val normalizedQuery = remember(query) { query.trim() }
    val visible = remember(groups, normalizedQuery) {
        filterAppGroups(groups) { searchText(it).contains(normalizedQuery, true) }
    }
    Column(modifier) {
        if (queryOverride == null) {
            com.example.globalminusone.ui.shared.GmoTextField(
                value = query,
                onValueChange = { inputQuery = it },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                label = { Text("搜索名称或包名") }
            )
            Spacer(Modifier.height(8.dp))
        }
        if (visible.isEmpty()) Text(if (entries.isEmpty()) "暂无可选项" else "没有匹配项")
        BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
            val columns = TabletAdaptiveUiPolicy.resolveSelectionGridColumns(maxWidth.value, minColumnWidthDp, maxColumns)
            IndexedSelectionBody(visible = visible, normalizedQuery = normalizedQuery, columns = columns, key = key, row = row)
        }
    }
}

@Composable
private fun <T> IndexedSelectionBody(
    visible: List<AppLetterGroup<T>>,
    normalizedQuery: String,
    columns: Int,
    key: (T) -> String,
    row: @Composable (T) -> Unit
) {
    val list = rememberLazyListState()
    val grid = rememberLazyGridState()
    val scope = rememberCoroutineScope()
    val latestColumns by rememberUpdatedState(columns)
    val queryResetTracker = remember { ListScrollResetTracker(normalizedQuery) }
    LaunchedEffect(normalizedQuery) {
        if (queryResetTracker.shouldReset(normalizedQuery)) {
            list.scrollToItem(0)
            grid.scrollToItem(0)
        }
    }
    val groupItemKeys = remember(visible, key) {
        buildUniqueGroupedLazyKeys(visible.map { it.apps }, prefix = "item:", keyOf = key)
    }
    val groupOffsets = remember(visible) { appGroupOffsets(visible.map { it.apps.size }) }
    Row(Modifier.fillMaxSize()) {
        if (columns <= 1) {
            IndexedSelectionColumn(
                visible = visible, groupItemKeys = groupItemKeys, list = list, row = row,
                modifier = Modifier.weight(1f).fillMaxHeight()
            )
        } else {
            IndexedSelectionGrid(
                visible = visible, groupItemKeys = groupItemKeys, grid = grid, columns = columns, row = row,
                modifier = Modifier.weight(1f).fillMaxHeight()
            )
        }
        Column(Modifier.width(32.dp).fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally) {
            visible.forEachIndexed { groupIndex, group ->
                val target = groupOffsets.getOrNull(groupIndex)
                Box(Modifier.fillMaxWidth().weight(1f).clickable(enabled = target != null) {
                    if (target != null) {
                        scope.launch { if (latestColumns > 1) grid.scrollToItem(target) else list.scrollToItem(target) }
                    }
                }, contentAlignment = Alignment.Center) { Text(group.letter, fontSize = 10.sp) }
            }
        }
    }
}

@Composable
private fun <T> IndexedSelectionColumn(
    visible: List<AppLetterGroup<T>>,
    groupItemKeys: List<List<String>>,
    list: androidx.compose.foundation.lazy.LazyListState,
    row: @Composable (T) -> Unit,
    modifier: Modifier = Modifier
) {
    LazyColumn(modifier, state = list, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        visible.forEachIndexed { groupIndex, group ->
            item("section-${group.letter}") { Text(group.letter, color = MaterialTheme.colorScheme.primary) }
            itemsIndexed(group.apps, key = { itemIndex, _ -> groupItemKeys[groupIndex][itemIndex] }) { _, item ->
                row(item)
            }
        }
    }
}

@Composable
private fun <T> IndexedSelectionGrid(
    visible: List<AppLetterGroup<T>>,
    groupItemKeys: List<List<String>>,
    grid: androidx.compose.foundation.lazy.grid.LazyGridState,
    columns: Int,
    row: @Composable (T) -> Unit,
    modifier: Modifier = Modifier
) {
    LazyVerticalGrid(
        columns = GridCells.Fixed(columns),
        state = grid,
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        visible.forEachIndexed { groupIndex, group ->
            item("section-${group.letter}", span = { GridItemSpan(maxLineSpan) }) {
                Text(group.letter, color = MaterialTheme.colorScheme.primary)
            }
            itemsIndexed(group.apps, key = { itemIndex, _ -> groupItemKeys[groupIndex][itemIndex] }) { _, item ->
                row(item)
            }
        }
    }
}
