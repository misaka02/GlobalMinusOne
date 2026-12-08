package com.example.globalminusone.ui.panel.cards

import android.icu.text.AlphabeticIndex
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.globalminusone.data.policy.TabletAdaptiveUiPolicy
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
    val visible = remember(groups, query) { filterAppGroups(groups) { searchText(it).contains(query.trim(), true) } }
    Column(modifier) {
        if (queryOverride == null) {
            OutlinedTextField(
                query, { inputQuery = it }, Modifier.fillMaxWidth(), singleLine = true,
                label = { Text("搜索名称或包名") }
            )
            Spacer(Modifier.height(8.dp))
        }
        if (visible.isEmpty()) Text(if (entries.isEmpty()) "暂无可选项" else "没有匹配项")
        BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
            val columns = TabletAdaptiveUiPolicy.resolveSelectionGridColumns(maxWidth.value, minColumnWidthDp, maxColumns)
            IndexedSelectionBody(visible = visible, query = query, columns = columns, key = key, row = row)
        }
    }
}

@Composable
private fun <T> IndexedSelectionBody(
    visible: List<AppLetterGroup<T>>,
    query: String,
    columns: Int,
    key: (T) -> String,
    row: @Composable (T) -> Unit
) {
    val list = rememberLazyListState()
    val grid = rememberLazyGridState()
    val scope = rememberCoroutineScope()
    LaunchedEffect(query, columns) {
        if (columns > 1) grid.scrollToItem(0) else list.scrollToItem(0)
    }
    Row(Modifier.fillMaxSize()) {
        if (columns <= 1) {
            IndexedSelectionColumn(visible = visible, list = list, key = key, row = row, modifier = Modifier.weight(1f).fillMaxHeight())
        } else {
            IndexedSelectionGrid(
                visible = visible, grid = grid, columns = columns, key = key, row = row,
                modifier = Modifier.weight(1f).fillMaxHeight()
            )
        }
        Column(Modifier.width(32.dp).fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally) {
            visible.forEachIndexed { groupIndex, group ->
                Box(Modifier.fillMaxWidth().weight(1f).clickable {
                    val target = visible.take(groupIndex).sumOf { 1 + it.apps.size }
                    scope.launch { if (columns > 1) grid.scrollToItem(target) else list.scrollToItem(target) }
                }, contentAlignment = Alignment.Center) { Text(group.letter, fontSize = 10.sp) }
            }
        }
    }
}

@Composable
private fun <T> IndexedSelectionColumn(
    visible: List<AppLetterGroup<T>>,
    list: androidx.compose.foundation.lazy.LazyListState,
    key: (T) -> String,
    row: @Composable (T) -> Unit,
    modifier: Modifier = Modifier
) {
    LazyColumn(modifier, state = list, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        visible.forEach { group ->
            item("section-${group.letter}") { Text(group.letter, color = MaterialTheme.colorScheme.primary) }
            items(group.apps, key = key) { row(it) }
        }
    }
}

@Composable
private fun <T> IndexedSelectionGrid(
    visible: List<AppLetterGroup<T>>,
    grid: androidx.compose.foundation.lazy.grid.LazyGridState,
    columns: Int,
    key: (T) -> String,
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
        visible.forEach { group ->
            item("section-${group.letter}", span = { GridItemSpan(maxLineSpan) }) {
                Text(group.letter, color = MaterialTheme.colorScheme.primary)
            }
            items(group.apps, key = key) { row(it) }
        }
    }
}
